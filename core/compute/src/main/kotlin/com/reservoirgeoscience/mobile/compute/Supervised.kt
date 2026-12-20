package com.reservoirgeoscience.mobile.compute

import com.reservoirgeoscience.mobile.compute.ElectrofaciesML.Classification
import com.reservoirgeoscience.mobile.compute.ElectrofaciesML.Dataset
import com.reservoirgeoscience.mobile.compute.ElectrofaciesML.Rng
import com.reservoirgeoscience.mobile.compute.ElectrofaciesML.Tree
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * "Supervised Learning" tab of the Windows ML module: core classes (ticked,
 * possibly merged into groups, minimum count), Random Forest, Gradient
 * Boosting or the majority-class reference, balanced class weights,
 * training-fit and out-of-bag diagnostics, variable importance.
 */
object Supervised {

    enum class Algo(val label: String, val tag: String) { RF("Random Forest", "RF"), GB("Gradient Boosting", "GB"), MAJOR("Majority class (reference)", "MAJ") }

    data class Params(
        val algo: Algo = Algo.RF,
        val nTrees: Int = 100, val maxDepth: Int = 14, val minLeaf: Int = 5, val mtry: Int = 0,
        val rounds: Int = 100, val gbDepth: Int = 3, val lr: Double = 0.1,
        val balanced: Boolean = true, val maxTrain: Int = 20000, val seed: Int = 42,
    )

    class Diag(
        val names: List<String>,
        val counts: List<Int>,
        val weights: List<Double>,
        val resub: BayesDiscriminant.Metrics,
        val oob: BayesDiscriminant.Metrics?,
        val oobN: Int,
        val importance: DoubleArray,
        val nLabelled: Int,
        val nUsed: Int,
    )

    /** Class table of the core labels: name → number of samples. */
    fun labelCounts(labels: Array<String?>): List<Pair<String, Int>> =
        labels.filterNotNull().filter { it.isNotBlank() }.groupingBy { it }.eachCount().toList().sortedBy { it.first }

    /** Applies the class table: unticked classes are dropped, groups merge classes. */
    fun applyGroups(labels: Array<String?>, use: Map<String, Boolean>, group: Map<String, String>): Array<String?> =
        Array(labels.size) { i -> labels[i]?.takeIf { it.isNotBlank() && use[it] != false }?.let { (group[it]?.trim()?.ifEmpty { null }) ?: it } }

    // ---------------------------------------------------------- gradient boosting

    /** Regression tree (Newton step) for boosting, as growReg in Windows. */
    private fun growReg(b: ByteArray, p: Int, g: DoubleArray, h: DoubleArray, idx0: IntArray, edges: List<DoubleArray>, maxDepth: Int, minLeaf: Int, lr: Double, lam: Double = 1.0): Tree {
        val feat = arrayListOf(-1); val thr = arrayListOf(0.0); val left = arrayListOf(-1); val right = arrayListOf(-1); val value = arrayListOf(0.0)
        data class Nd(val id: Int, val idx: IntArray, val d: Int)
        val stack = ArrayDeque<Nd>(); stack.addLast(Nd(0, idx0, 0))
        var nid = 1
        val nbMax = edges.maxOf { it.size + 1 }
        val hg = DoubleArray(nbMax); val hh = DoubleArray(nbMax); val cnt = IntArray(nbMax)
        while (stack.isNotEmpty()) {
            val nd = stack.removeLast(); val idx = nd.idx; val m = idx.size
            var gs = 0.0; var hs = 0.0
            for (i in 0 until m) { gs += g[idx[i]]; hs += h[idx[i]] }
            value[nd.id] = -gs / (hs + lam) * lr
            if (nd.d >= maxDepth || m < 2 * minLeaf) continue
            val base = gs * gs / (hs + lam)
            var bestG = 1e-9; var bf = -1; var bb = -1
            for (j in 0 until p) {
                val nb = edges[j].size + 1
                if (nb < 2) continue
                java.util.Arrays.fill(hg, 0, nb, 0.0); java.util.Arrays.fill(hh, 0, nb, 0.0); java.util.Arrays.fill(cnt, 0, nb, 0)
                for (i in 0 until m) { val s = idx[i]; val bi = b[s * p + j].toInt() and 0xFF; hg[bi] += g[s]; hh[bi] += h[s]; cnt[bi]++ }
                var gl = 0.0; var hl = 0.0; var nl = 0
                for (bin in 0 until nb - 1) {
                    gl += hg[bin]; hl += hh[bin]; nl += cnt[bin]
                    if (nl < minLeaf || m - nl < minLeaf) continue
                    val gain = gl * gl / (hl + lam) + (gs - gl) * (gs - gl) / (hs - hl + lam) - base
                    if (gain > bestG) { bestG = gain; bf = j; bb = bin }
                }
            }
            if (bf < 0) continue
            val li = ArrayList<Int>(); val ri = ArrayList<Int>()
            for (i in 0 until m) { if ((b[idx[i] * p + bf].toInt() and 0xFF) <= bb) li += idx[i] else ri += idx[i] }
            val a = nid++; val c = nid++
            repeat(2) { feat += -1; thr += 0.0; left += -1; right += -1; value += 0.0 }
            feat[nd.id] = bf; thr[nd.id] = edges[bf][bb]; left[nd.id] = a; right[nd.id] = c
            stack.addLast(Nd(a, li.toIntArray(), nd.d + 1)); stack.addLast(Nd(c, ri.toIntArray(), nd.d + 1))
        }
        return Tree(feat.toIntArray(), thr.toDoubleArray(), left.toIntArray(), right.toIntArray(), value.toDoubleArray())
    }

    class Boost(val k: Int, val p: Int, val base: DoubleArray, val rounds: List<List<Tree>>, val importance: DoubleArray, val nUsed: Int, val counts: DoubleArray, val cw: DoubleArray)

    fun trainBoost(x: DoubleArray, n: Int, p: Int, y: IntArray, k: Int, par: Params): Boost {
        val idx = ElectrofaciesML.stratSample(y, k, par.maxTrain, par.seed); val m = idx.size
        val xs = DoubleArray(m * p); val ys = IntArray(m)
        for (i in 0 until m) { ys[i] = y[idx[i]]; for (j in 0 until p) xs[i * p + j] = x[idx[i] * p + j] }
        val cnt0 = DoubleArray(k); for (v in ys) cnt0[v]++
        val nz = cnt0.count { it > 0 }
        val cw = DoubleArray(k) { c -> if (!par.balanced) 1.0 else if (cnt0[c] > 0) m / (nz * cnt0[c]) else 0.0 }
        val prior = DoubleArray(k) { cnt0[it] / m }
        val edges = ElectrofaciesML.makeEdges(xs, m, p, 64, par.seed)
        val b = ElectrofaciesML.binData(xs, m, p, edges)
        val w = DoubleArray(m) { cw[ys[it]] }
        val r = Rng((par.seed.toLong() * 977 + 3).toInt())
        val fm = DoubleArray(m * k); val base = DoubleArray(k) { ln(max(prior[it], 1e-6)) }
        for (i in 0 until m) for (c in 0 until k) fm[i * k + c] = base[c]
        val g = DoubleArray(m); val h = DoubleArray(m); val pr = DoubleArray(k)
        val imp = DoubleArray(p)
        val rounds = ArrayList<List<Tree>>()
        repeat(par.rounds) {
            val sub = ArrayList<Int>(); for (i in 0 until m) if (r.next() < 0.8) sub += i
            val sI = sub.toIntArray(); val round = ArrayList<Tree>(); val p2 = DoubleArray(m * k)
            for (i in 0 until m) {
                var mx = Double.NEGATIVE_INFINITY; for (c in 0 until k) if (fm[i * k + c] > mx) mx = fm[i * k + c]
                var s = 0.0; for (c in 0 until k) { pr[c] = exp(fm[i * k + c] - mx); s += pr[c] }
                for (c in 0 until k) p2[i * k + c] = pr[c] / s
            }
            for (c in 0 until k) {
                for (i in 0 until m) { val pk = p2[i * k + c]; g[i] = (pk - if (ys[i] == c) 1.0 else 0.0) * w[i]; h[i] = max(pk * (1 - pk), 1e-6) * w[i] }
                val t = growReg(b, p, g, h, sI, edges, par.gbDepth, par.minLeaf, par.lr)
                round += t
                for (i in 0 until m) fm[i * k + c] += t.value[ElectrofaciesML.leafOf(t, xs, i * p)]
                for (q in t.feat) if (q >= 0) imp[q] += 1.0
            }
            rounds += round
        }
        val tot = imp.sum()
        return Boost(k, p, base, rounds, DoubleArray(p) { if (tot > 0) imp[it] / tot else 0.0 }, m, cnt0, cw)
    }

    fun predictBoost(bm: Boost, x: DoubleArray, n: Int): DoubleArray {
        val k = bm.k; val pr = DoubleArray(n * k); val f = DoubleArray(k)
        for (i in 0 until n) {
            for (c in 0 until k) f[c] = bm.base[c]
            for (round in bm.rounds) for (c in 0 until k) { val t = round[c]; f[c] += t.value[ElectrofaciesML.leafOf(t, x, i * bm.p)] }
            var mx = Double.NEGATIVE_INFINITY; for (c in 0 until k) if (f[c] > mx) mx = f[c]
            var s = 0.0; for (c in 0 until k) { f[c] = exp(f[c] - mx); s += f[c] }
            for (c in 0 until k) pr[i * k + c] = f[c] / s
        }
        return pr
    }

    private fun recall(y: IntArray, pred: IntArray, k: Int): BayesDiscriminant.Metrics {
        val conf = DoubleArray(k * k)
        for (i in y.indices) conf[y[i] * k + pred[i]] += 1.0
        return BayesDiscriminant.metrics(conf, k)
    }

    private fun argmax(pr: DoubleArray, n: Int, k: Int): Pair<IntArray, DoubleArray> {
        val lab = IntArray(n); val conf = DoubleArray(n)
        for (i in 0 until n) { var b = 0; var bv = -1.0; for (c in 0 until k) if (pr[i * k + c] > bv) { bv = pr[i * k + c]; b = c }; lab[i] = b; conf[i] = bv }
        return lab to conf
    }

    /**
     * Trains on the labelled samples ([labels] already grouped) and classifies
     * every sample of the interval. The classes are proposals, never a core
     * description.
     */
    fun run(ds: Dataset, labels: Array<String?>, par: Params): Pair<Classification, Diag> {
        require(labels.size == ds.n)
        val names = labels.filterNotNull().filter { it.isNotBlank() }.distinct().sorted()
        require(names.size >= 2) { "At least 2 classes must be kept (found ${names.size})." }
        val rows = (0 until ds.n).filter { !labels[it].isNullOrBlank() }
        require(rows.size >= 10) { "Too few labelled samples (${rows.size})." }
        val p = ds.p; val k = names.size
        val xt = DoubleArray(rows.size * p) { val r = rows[it / p]; ds.x[r * p + it % p] }
        val yt = IntArray(rows.size) { names.indexOf(labels[rows[it]]) }
        val counts = IntArray(k).also { c -> yt.forEach { c[it]++ } }
        val pr: DoubleArray; val prTrain: DoubleArray
        var oob: BayesDiscriminant.Metrics? = null; var oobN = 0
        val imp: DoubleArray; val nUsed: Int; val cw: DoubleArray
        when (par.algo) {
            Algo.RF -> {
                val f = ElectrofaciesML.trainForest(xt, rows.size, p, yt, k, par.nTrees, par.maxDepth, par.minLeaf, par.mtry, par.seed, par.maxTrain, par.balanced)
                pr = ElectrofaciesML.predict(f, ds.x, ds.n); prTrain = ElectrofaciesML.predict(f, xt, rows.size)
                if (f.oobAccuracy != null) oob = BayesDiscriminant.Metrics(f.oobAccuracy, f.oobBalanced ?: Double.NaN, f.oobRecall)
                imp = f.importance; nUsed = f.nUsed
                val nz = counts.count { it > 0 }
                cw = DoubleArray(k) { c -> if (!par.balanced) 1.0 else if (counts[c] > 0) rows.size.toDouble() / (nz * counts[c]) else 0.0 }
            }
            Algo.GB -> {
                val bm = trainBoost(xt, rows.size, p, yt, k, par)
                pr = predictBoost(bm, ds.x, ds.n); prTrain = predictBoost(bm, xt, rows.size)
                imp = bm.importance; nUsed = bm.nUsed; cw = bm.cw
            }
            Algo.MAJOR -> {
                val prior = DoubleArray(k) { counts[it].toDouble() / rows.size }
                pr = DoubleArray(ds.n * k) { prior[it % k] }; prTrain = DoubleArray(rows.size * k) { prior[it % k] }
                imp = DoubleArray(p); nUsed = rows.size; cw = DoubleArray(k) { 1.0 }
            }
        }
        val (lab, conf) = argmax(pr, ds.n, k)
        val resub = recall(yt, argmax(prTrain, rows.size, k).first, k)
        if (oob != null) oobN = rows.size
        val diag = Diag(names, counts.toList(), cw.toList(), resub, oob, oobN, imp, rows.size, nUsed)
        val details = buildList {
            add("Trained on ${rows.size} labelled samples" + (if (nUsed < rows.size) " ($nUsed used, stratified subsampling)" else "") + ".")
            add("Fit to the training data: accuracy %.3f · balanced accuracy %.3f (optimistic: nearby samples resemble each other).".format(resub.acc, resub.bacc))
            oob?.let { add("Out-of-bag: accuracy %.3f · balanced %.3f (also optimistic, depth correlation).".format(it.acc, it.bacc)) }
            add("Model learned from the core: its outputs are PROPOSALS, never a sedimentological description.")
        }
        val stats = ElectrofaciesML.classStats(ds, lab, k, names, (0 until k).map { ElectrofaciesML.PALETTE[it % ElectrofaciesML.PALETTE.size] })
        val cls = Classification(ds, lab, stats, null, conf, par.algo.label, details, tag = "EF_${par.algo.tag}")
        return cls to diag
    }
}
