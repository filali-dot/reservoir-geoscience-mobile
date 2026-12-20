package com.reservoirgeoscience.mobile.compute

import com.reservoirgeoscience.mobile.compute.ElectrofaciesML.Classification
import com.reservoirgeoscience.mobile.compute.ElectrofaciesML.Rng
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max

/**
 * Bayes discriminant analysis of the Windows "Density & modes" tab
 * (EasyTrace-style): the training sample is made of the typical samples of
 * the chosen density peaks; a linear, quadratic or non-parametric rule then
 * assigns every sample with a "good assignment probability". Ported from
 * bayesFit / bayesPost / mkFolds / bayesValidate / bayesAssign.
 */
object BayesDiscriminant {

    enum class Method(val label: String) {
        LINEAR("Linear (common covariance)"), QUAD("Quadratic (one covariance per class)"), NONPAR("Non-parametric (Gaussian kernel)"),
    }

    data class Options(val method: Method = Method.LINEAR, val proportional: Boolean = false, val h: Double = 0.4, val cap: Int = 1500, val seed: Int = 42)

    class Rule(
        val method: Method, val k: Int, val p: Int, val mu: DoubleArray, val logp: DoubleArray, val cnt: IntArray,
        val sinv: DoubleArray? = null, val sc: List<DoubleArray>? = null, val ld: DoubleArray? = null,
        val t: FloatArray? = null, val tl: IntArray? = null, val tn: IntArray? = null, val nT: Int = 0, val h: Double = 0.0,
    )

    /** Gauss–Jordan inverse with the log of |determinant|; null if singular. */
    fun invLog(a0: DoubleArray, p: Int): Pair<DoubleArray, Double>? {
        val w = 2 * p
        val a = DoubleArray(p * w)
        for (i in 0 until p) { for (j in 0 until p) a[i * w + j] = a0[i * p + j]; a[i * w + p + i] = 1.0 }
        var ld = 0.0
        for (i in 0 until p) {
            var pv = i; var mx = abs(a[i * w + i])
            for (k in i + 1 until p) if (abs(a[k * w + i]) > mx) { mx = abs(a[k * w + i]); pv = k }
            if (mx < 1e-14) return null
            if (pv != i) for (j in 0 until w) { val t = a[i * w + j]; a[i * w + j] = a[pv * w + j]; a[pv * w + j] = t }
            val d = a[i * w + i]; ld += ln(abs(d))
            for (j in 0 until w) a[i * w + j] /= d
            for (k in 0 until p) if (k != i) { val f = a[k * w + i]; if (f != 0.0) for (j in 0 until w) a[k * w + j] -= f * a[i * w + j] }
        }
        val inv = DoubleArray(p * p)
        for (i in 0 until p) for (j in 0 until p) inv[i * p + j] = a[i * w + p + j]
        return inv to ld
    }

    fun fit(z: FloatArray, lab: IntArray, rows: List<Int>, p: Int, k: Int, o: Options): Rule {
        val nAll = rows.size
        val cnt = IntArray(k); val mu = DoubleArray(k * p)
        for (ri in rows) { val c = lab[ri]; cnt[c]++; for (j in 0 until p) mu[c * p + j] += z[ri * p + j] }
        for (c in 0 until k) for (j in 0 until p) mu[c * p + j] /= max(1, cnt[c]).toDouble()
        val logp = DoubleArray(k) { c -> ln(if (o.proportional) max(1, cnt[c]).toDouble() / nAll else 1.0 / k) }
        if (o.method != Method.NONPAR) {
            val cov = List(k) { DoubleArray(p * p) }; val pool = DoubleArray(p * p)
            for (ri in rows) {
                val c = lab[ri]
                for (q in 0 until p) {
                    val dq = z[ri * p + q] - mu[c * p + q]
                    for (r in 0 until p) { val v = dq * (z[ri * p + r] - mu[c * p + r]); cov[c][q * p + r] += v; pool[q * p + r] += v }
                }
            }
            for (q in 0 until p * p) pool[q] /= max(1, nAll - k).toDouble()
            for (q in 0 until p) pool[q * p + q] += 1e-6
            if (o.method == Method.LINEAR) {
                val il = invLog(pool, p) ?: error("Singular covariance: remove a redundant variable.")
                return Rule(o.method, k, p, mu, logp, cnt, sinv = il.first)
            }
            val scs = ArrayList<DoubleArray>(); val ld = DoubleArray(k)
            for (c in 0 until k) {
                val s = DoubleArray(p * p); val nc = max(1, cnt[c] - 1).toDouble()
                for (q in 0 until p * p) s[q] = 0.9 * cov[c][q] / nc + 0.1 * pool[q]
                for (q in 0 until p) s[q * p + q] += 1e-6
                val iq = invLog(s, p) ?: error("Singular covariance in class ${c + 1}.")
                scs += iq.first; ld[c] = iq.second
            }
            return Rule(o.method, k, p, mu, logp, cnt, sc = scs, ld = ld)
        }
        val byC = List(k) { ArrayList<Int>() }
        for (ri in rows) byC[lab[ri]] += ri
        val keep = (0 until k).map { c ->
            val l = byC[c]
            if (l.size > o.cap) ElectrofaciesML.sampleIdx(l.size, o.cap, o.seed + c).map { l[it] } else l
        }
        val tot = keep.sumOf { it.size }
        val t = FloatArray(tot * p); val tl = IntArray(tot); val tn = IntArray(k)
        var ti = 0
        keep.forEachIndexed { cc, l -> tn[cc] = l.size; for (ri in l) { for (j in 0 until p) t[ti * p + j] = z[ri * p + j]; tl[ti] = cc; ti++ } }
        return Rule(o.method, k, p, mu, logp, cnt, t = t, tl = tl, tn = tn, nT = tot, h = o.h)
    }

    /** Posterior probabilities of row [zo] (offset in [z]) into [post]; returns the best class. */
    fun post(rule: Rule, z: FloatArray, zo: Int, post: DoubleArray): Int {
        val k = rule.k; val p = rule.p
        var s = 0.0
        if (rule.method == Method.NONPAR) {
            val h2 = 2 * rule.h * rule.h; val sc = DoubleArray(k); var ref = Double.POSITIVE_INFINITY; val t = rule.t!!
            for (ti in 0 until rule.nT) {
                var d = 0.0; val to = ti * p
                for (j in 0 until p) { val df = z[zo + j].toDouble() - t[to + j]; d += df * df }
                if (d < ref) {
                    var f = exp(-(ref - d) / h2)
                    if (ref == Double.POSITIVE_INFINITY) f = 0.0
                    for (c in 0 until k) sc[c] *= f
                    ref = d
                }
                sc[rule.tl!![ti]] += exp(-(d - ref) / h2)
            }
            for (c in 0 until k) { post[c] = (sc[c] / rule.tn!![c]) * exp(rule.logp[c]); s += post[c] }
            if (!(s > 0)) for (c in 0 until k) post[c] = 1.0 / k else for (c in 0 until k) post[c] /= s
        } else {
            val sco = DoubleArray(k); var mx = Double.NEGATIVE_INFINITY
            val dd = DoubleArray(p)
            for (c in 0 until k) {
                for (j in 0 until p) dd[j] = z[zo + j] - rule.mu[c * p + j]
                val a = if (rule.method == Method.LINEAR) rule.sinv!! else rule.sc!![c]
                var m2 = 0.0
                for (j in 0 until p) { var r2 = 0.0; for (q in 0 until p) r2 += a[j * p + q] * dd[q]; m2 += dd[j] * r2 }
                sco[c] = rule.logp[c] - 0.5 * m2 - if (rule.method == Method.QUAD) 0.5 * rule.ld!![c] else 0.0
                if (sco[c] > mx) mx = sco[c]
            }
            for (c in 0 until k) { post[c] = exp(sco[c] - mx); s += post[c] }
            for (c in 0 until k) post[c] /= s
        }
        var b = 0
        for (c in 1 until k) if (post[c] > post[b]) b = c
        return b
    }

    /** Stratified k folds (same shuffling as Windows). */
    fun folds(rows: List<Int>, lab: IntArray, nf: Int, seed: Int): Map<Int, Int> {
        val fold = HashMap<Int, Int>()
        val r = Rng(seed * 31 + 5)
        val byC = sortedMapOf<Int, MutableList<Int>>()
        for (ri in rows) byC.getOrPut(lab[ri]) { ArrayList() } += ri
        for ((_, l) in byC) {
            for (i in l.size - 1 downTo 1) { val j = floor(r.next() * (i + 1)).toInt(); val t = l[i]; l[i] = l[j]; l[j] = t }
            l.forEachIndexed { ix, ri -> fold[ri] = ix % nf }
        }
        return fold
    }

    class Metrics(val acc: Double, val bacc: Double, val recall: List<Double?>)

    fun metrics(conf: DoubleArray, k: Int): Metrics {
        var tot = 0.0; var ok = 0.0; var sr = 0.0; var nr = 0
        val rec = (0 until k).map { c ->
            var sup = 0.0; for (j in 0 until k) sup += conf[c * k + j]
            val tp = conf[c * k + c]; tot += sup; ok += tp
            if (sup > 0) { sr += tp / sup; nr++; tp / sup } else null
        }
        return Metrics(if (tot > 0) ok / tot else Double.NaN, if (nr > 0) sr / nr else Double.NaN, rec)
    }

    class Validation(val direct: DoubleArray, val cv: DoubleArray?, val folds: Int, val skipped: Int)

    private fun confusion(z: FloatArray, lab: IntArray, rows: List<Int>, rule: Rule, p: Int, k: Int, into: DoubleArray = DoubleArray(k * k)): DoubleArray {
        val pp = DoubleArray(k)
        for (ri in rows) { val b = post(rule, z, ri * p, pp); into[lab[ri] * k + b] += 1.0 }
        return into
    }

    /** Direct validation (training re-assigned) and stratified k-fold cross-validation ([nFolds] = 0: none). */
    fun validate(z: FloatArray, lab: IntArray, rows: List<Int>, p: Int, k: Int, o: Options, nFolds: Int, progress: (String) -> Unit = {}): Validation {
        val rule = fit(z, lab, rows, p, k, o)
        val direct = confusion(z, lab, rows, rule, p, k)
        if (nFolds < 2) return Validation(direct, null, 0, 0)
        val fo = folds(rows, lab, nFolds, o.seed)
        val c = DoubleArray(k * k); var fails = 0
        for (a in 0 until nFolds) {
            val tr = ArrayList<Int>(); val te = ArrayList<Int>()
            for (ri in rows) if (fo[ri] == a) te += ri else tr += ri
            if (te.isEmpty() || tr.isEmpty()) continue
            if (tr.map { lab[it] }.toSet().size < k) fails++
            try { confusion(z, lab, te, fit(z, lab, tr, p, k, o), p, k, c) } catch (e: IllegalStateException) { fails++ }
            progress("Cross-validation… ${(a + 1) * 100 / nFolds} %")
        }
        return Validation(direct, c, nFolds, fails)
    }

    /**
     * Assigns every sample of [src] (a Density & modes result) with the rule
     * built on its typical samples. Class order and names are kept.
     */
    fun assign(src: Classification, o: Options, lowT: Double = 0.5, progress: (String) -> Unit = {}): Classification {
        val ds = src.dataset; val n = ds.n; val p = ds.p; val k = src.classes.size
        val typ = src.typical ?: error("Create the classes from the density peaks first.")
        val z = DensityModes.zp(ds).z
        val rows = (0 until n).filter { typ[it] }
        require(rows.size >= 20) { "Training sample too small (${rows.size})." }
        require(rows.map { src.labels[it] }.toSet().size == k) { "A class has no training sample." }
        val rule = fit(z, src.labels, rows, p, k, o)
        val lab = IntArray(n); val conf = DoubleArray(n); val pp = DoubleArray(k)
        for (i in 0 until n) {
            val b = post(rule, z, i * p, pp); lab[i] = b; conf[i] = pp[b]
            if (i % 2000 == 0) progress("Assigning the samples… ${i * 100 / n} %")
        }
        val c = DoubleArray(k * p); val cnt = IntArray(k)
        for (ri in rows) { cnt[src.labels[ri]]++; for (j in 0 until p) c[src.labels[ri] * p + j] += ds.x[ri * p + j] }
        for (cc in 0 until k) for (j in 0 until p) c[cc * p + j] /= max(1, cnt[cc]).toDouble()
        val nLow = conf.count { it < lowT }
        val names = src.classes.map { it.code.substringAfter(' ', "").takeIf { s -> s.isNotBlank() } }
        val mName = when (o.method) { Method.LINEAR -> "linear"; Method.QUAD -> "quadratic"; Method.NONPAR -> "non-parametric" }
        val extra = buildList {
            add("Method: ${o.method.label} · a priori probabilities: " + (if (o.proportional) "proportional to class weight" else "identical") + if (o.method == Method.NONPAR) " · kernel h = %.3f".format(o.h) else "")
            add("Training samples: ${rows.size} (${cnt.joinToString(" / ")})")
            add("Atypical (probability < %.2f): $nLow of $n (%.1f %%)".format(lowT, nLow * 100.0 / n))
            add("Statistical classes (UC), NOT validated facies: check the atypical samples on the crossplots.")
        }
        return Clustering.finalize(
            ds, Clustering.Raw(lab, c, conf = conf), k, keepOrder = true, method = "Bayes $mName (k = $k)", tag = "EF_BAY$k", seed = o.seed,
            names = names, typical = typ, extra = extra,
        )
    }

    /** Indicative minimum of training samples per class for [p] variables. */
    fun needed(method: Method, p: Int): Int = when (method) { Method.LINEAR -> 10 * p; Method.QUAD -> 30 * p; Method.NONPAR -> 100 * p }
}
