package com.reservoirgeoscience.mobile.compute

import com.reservoirgeoscience.mobile.model.Curve
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Electrofacies by machine learning, ported from the ML module of the Windows
 * software (RESERVOIR-GEOSCIENCE_ML phase 13): data set on a regular depth
 * grid, robust / z normalisation, K-Means++ (classes ordered by PC1, named
 * UC1..UCk), quality indices, and Random Forest (Gini, 64 bins, balanced
 * class weights, out-of-bag score). Same random generator and seeds, so the
 * same data give the same classes as in Windows.
 */
object ElectrofaciesML {

    // ---------------------------------------------------------------- tools

    /** mulberry32, as in Windows. */
    class Rng(seed: Int) {
        private var a = seed
        fun next(): Double {
            a += 0x6D2B79F5
            var t = (a xor (a ushr 15)) * (1 or a)
            t = (t + (t xor (t ushr 7)) * (61 or t)) xor t
            return ((t xor (t ushr 14)).toLong() and 0xFFFFFFFFL) / 4294967296.0
        }
    }

    internal fun seedOf(v: Long): Int = v.toInt()

    /** -999.25 and similar null values are missing, as in Windows. */
    fun sentinel(v: Double): Double? = if (!v.isFinite() || v < -900) null else v

    fun quantile(sorted: DoubleArray, p: Double): Double {
        val n = sorted.size
        val i = (n - 1) * p
        val lo = floor(i).toInt(); val hi = ceil(i).toInt()
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (i - lo)
    }

    data class Stats(val n: Int, val mean: Double, val sd: Double, val min: Double, val max: Double, val med: Double, val q1: Double, val q3: Double)

    fun stats(a: DoubleArray): Stats? {
        val s = a.filter { it.isFinite() }.sorted().toDoubleArray()
        val n = s.size
        if (n == 0) return null
        val m = s.sum() / n
        var v = 0.0
        for (x in s) v += (x - m) * (x - m)
        v = if (n > 1) v / (n - 1) else 0.0
        return Stats(n, m, sqrt(v), s[0], s[n - 1], quantile(s, .5), quantile(s, .25), quantile(s, .75))
    }

    /** Linear resampling on [grid], only between valid samples at most [maxGap] (or 1.5 steps) apart. */
    fun resample(d: DoubleArray, v: Array<Double?>, grid: DoubleArray, maxGap: Double): Array<Double?> {
        val dv = ArrayList<Double>(); val vv = ArrayList<Double>()
        val n = d.size
        for (i in 0 until n) { val x = v[i]; if (x != null && d[i].isFinite()) { dv += d[i]; vv += x } }
        val step = if (n > 1) abs((d[n - 1] - d[0]) / (n - 1)) else 0.0
        val lim = max(maxGap, step * 1.5001)
        val out = arrayOfNulls<Double>(grid.size)
        val m = dv.size
        var lo = 0
        for (i in grid.indices) {
            val z = grid[i]
            if (m < 1 || z < dv[0] - 1e-9 || z > dv[m - 1] + 1e-9) continue
            while (lo < m - 2 && dv[lo + 1] <= z) lo++
            if (m == 1) { if (abs(z - dv[0]) < 1e-9) out[i] = vv[0]; continue }
            val a = lo; val b = lo + 1
            if (z < dv[a] - 1e-9) continue
            val gap = dv[b] - dv[a]
            if (gap > lim + 1e-9) continue
            out[i] = if (gap <= 0) vv[a] else vv[a] + (vv[b] - vv[a]) * (z - dv[a]) / gap
        }
        return out
    }

    // ---------------------------------------------------------------- data set

    /** Quantities used as inputs, with the plausible ranges of Windows (RANGE). */
    enum class Canon(val label: String, val unit: String, val lo: Double, val hi: Double) {
        GR("GR", "API", 0.0, 600.0), RHOB("RHOB", "g/cc", 1.0, 3.3), NPHI("NPHI", "v/v", -0.2, 1.0),
        DT("DT", "µs/ft", 30.0, 250.0), PEF("PEF", "b/e", 0.0, 25.0), RES("RES", "Ω·m", 0.01, 100000.0), OTHER("", "", Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY),
    }

    fun canonOf(name: String): Canon {
        val n = name.uppercase()
        return when {
            n in CurveAliases.GR + CurveAliases.GR_EXTRA -> Canon.GR
            n in CurveAliases.RHOB + CurveAliases.RHOB_EXTRA -> Canon.RHOB
            n in CurveAliases.NPHI + CurveAliases.NPHI_EXTRA -> Canon.NPHI
            n in CrossplotLibrary.DT_NAMES -> Canon.DT
            n in CrossplotLibrary.PE_NAMES -> Canon.PEF
            n in CurveAliases.RT + CurveAliases.RT_EXTRA || n.startsWith("RES") || n.startsWith("ILD") || n.startsWith("LLD") -> Canon.RES
            else -> Canon.OTHER
        }
    }

    enum class Norm { NONE, Z, ROBUST }

    data class NormParam(val c: Double, val s: Double)

    data class Dataset(
        val keys: List<String>,
        val log10: List<Boolean>,
        val step: Double,
        /** Depth of each complete sample. */
        val depth: DoubleArray,
        /** Raw values (log10 for resistivities), n × p row-major. */
        val raw: DoubleArray,
        /** Normalised values, n × p. */
        val x: DoubleArray,
        val norm: List<NormParam>,
        val gridSize: Int,
        val incomplete: Int,
        val notes: List<String>,
    ) {
        val n: Int get() = depth.size
        val p: Int get() = keys.size
    }

    /**
     * Builds the data set of one well (buildDataset): common interval of the
     * curves, optional top/bottom, NPHI % → v/v, range QC, resampling on the
     * median step, log10 of resistivities, complete samples only, normalisation.
     */
    fun buildDataset(
        curves: List<Curve>,
        top: Double? = null,
        bottom: Double? = null,
        norm: Norm = Norm.ROBUST,
        rangeQc: Boolean = true,
        logRes: Boolean = true,
        maxGap: Double = 0.0,
    ): Dataset {
        require(curves.isNotEmpty()) { "No variable selected." }
        val p = curves.size
        val canons = curves.map { canonOf(it.name) }
        val notes = mutableListOf<String>()
        val steps = curves.mapNotNull { c -> if (c.depths.size > 1) abs((c.depths.last() - c.depths.first()) / (c.depths.size - 1)) else null }.sorted()
        var step = if (steps.isNotEmpty()) quantile(steps.toDoubleArray(), .5) else 0.1524
        step = Math.round(step * 100000) / 100000.0
        require(step > 0) { "No depth step." }
        var d0 = Double.NEGATIVE_INFINITY; var d1 = Double.POSITIVE_INFINITY
        for (c in curves) {
            var a: Double? = null; var b: Double? = null
            for (i in c.depths.indices) if (sentinel(c.values[i]) != null) { if (a == null) a = c.depths[i]; b = c.depths[i] }
            if (a == null) { d0 = Double.POSITIVE_INFINITY } else { d0 = max(d0, a); d1 = min(d1, b!!) }
        }
        if (top != null) d0 = max(d0, top)
        if (bottom != null) d1 = min(d1, bottom)
        require(d1 > d0) { "No interval common to all curves." }
        val g0 = ceil(d0 / step - 1e-9) * step
        val gridL = ArrayList<Double>()
        var k = 0
        while (g0 + k * step <= d1 + 1e-9) { gridL += Math.round((g0 + k * step) * 10000) / 10000.0; k++ }
        val grid = gridL.toDoubleArray()
        val log = canons.map { it == Canon.RES && logRes }
        val cols = curves.mapIndexed { fi, c ->
            val canon = canons[fi]
            var vv: Array<Double?> = Array(c.values.size) { sentinel(c.values[it]) }
            if (canon == Canon.NPHI) {
                val s0 = stats(vv.filterNotNull().toDoubleArray())
                if (s0 != null && s0.q3 > 1.5) { vv = Array(vv.size) { vv[it]?.div(100) }; notes += "${c.name}: % → v/v" }
            }
            if (rangeQc && canon != Canon.OTHER) {
                var nr = 0
                vv = Array(vv.size) { i -> vv[i]?.let { x -> if (x < canon.lo || x > canon.hi) { nr++; null } else x } }
                if (nr > 0) notes += "${c.name}: $nr samples out of the plausible range removed"
            }
            var out = resample(c.depths, vv, grid, maxGap)
            if (log[fi]) out = Array(out.size) { i -> out[i]?.let { x -> if (x > 0) log10(x) else null } }
            out
        }
        val depth = ArrayList<Double>(); val raw = ArrayList<Double>()
        var inc = 0
        for (i in grid.indices) {
            if (cols.any { it[i] == null }) { inc++; continue }
            depth += grid[i]
            for (j in 0 until p) raw += cols[j][i]!!
        }
        val n = depth.size
        require(n > 0) { "No complete sample: the curves do not overlap." }
        val rawA = raw.toDoubleArray()
        val par = fitNorm(rawA, n, p, norm)
        val x = DoubleArray(n * p) { idx -> val j = idx % p; (rawA[idx] - par[j].c) / par[j].s }
        return Dataset(curves.map { it.name }, log, step, depth.toDoubleArray(), rawA, x, par, grid.size, inc, notes)
    }

    fun fitNorm(raw: DoubleArray, n: Int, p: Int, type: Norm): List<NormParam> = (0 until p).map { j ->
        val s = stats(DoubleArray(n) { raw[it * p + j] })
        when {
            s == null || type == Norm.NONE -> NormParam(0.0, 1.0)
            type == Norm.ROBUST -> { val sc = (s.q3 - s.q1) / 1.349; NormParam(s.med, if (sc > 0) sc else if (s.sd > 0) s.sd else 1.0) }
            else -> NormParam(s.mean, if (s.sd > 0) s.sd else 1.0)
        }
    }

    // ---------------------------------------------------------------- K-Means

    internal fun d2(x: DoubleArray, i: Int, c: DoubleArray, ci: Int, p: Int): Double {
        var s = 0.0; val a = i * p; val b = ci * p
        for (j in 0 until p) { val t = x[a + j] - c[b + j]; s += t * t }
        return s
    }

    internal fun kpp(x: DoubleArray, n: Int, p: Int, k: Int, r: Rng): DoubleArray {
        val c = DoubleArray(k * p)
        val d = DoubleArray(n) { Double.POSITIVE_INFINITY }
        var i = floor(r.next() * n).toInt()
        for (ci in 0 until k) {
            if (ci > 0) {
                var tot = 0.0
                for (j in 0 until n) tot += d[j]
                val u = r.next() * tot
                var acc = 0.0
                i = n - 1
                for (j in 0 until n) { acc += d[j]; if (acc >= u && d[j] > 0) { i = j; break } }
            }
            for (j in 0 until p) c[ci * p + j] = x[i * p + j]
            for (j in 0 until n) { val dd = d2(x, j, c, ci, p); if (dd < d[j]) d[j] = dd }
        }
        return c
    }

    private fun assign(x: DoubleArray, n: Int, p: Int, c: DoubleArray, k: Int, lab: IntArray): Pair<Int, Double> {
        var ch = 0; var inertia = 0.0
        for (i in 0 until n) {
            var b = 0; var bd = Double.POSITIVE_INFINITY
            for (ci in 0 until k) { val dd = d2(x, i, c, ci, p); if (dd < bd) { bd = dd; b = ci } }
            if (lab[i] != b) { lab[i] = b; ch++ }
            inertia += bd
        }
        return ch to inertia
    }

    class KMeansResult(val lab: IntArray, val centers: DoubleArray, val inertia: Double)

    internal fun lloyd(x: DoubleArray, n: Int, p: Int, c: DoubleArray, k: Int, maxIter: Int): KMeansResult {
        val lab = IntArray(n) { -1 }
        var it = 0
        while (it < maxIter) {
            val res = assign(x, n, p, c, k, lab)
            val s = DoubleArray(k * p); val nn = IntArray(k)
            for (i in 0 until n) { val ci = lab[i]; nn[ci]++; for (j in 0 until p) s[ci * p + j] += x[i * p + j] }
            for (ci in 0 until k) {
                if (nn[ci] == 0) {
                    var far = 0; var fd = -1.0
                    for (i in 0 until n) { val dd = d2(x, i, c, lab[i], p); if (dd > fd) { fd = dd; far = i } }
                    for (j in 0 until p) c[ci * p + j] = x[far * p + j]
                    lab[far] = ci
                    continue
                }
                for (j in 0 until p) c[ci * p + j] = s[ci * p + j] / nn[ci]
            }
            if (res.first == 0 && it > 0) break
            it++
        }
        val res = assign(x, n, p, c, k, lab)
        return KMeansResult(lab, c, res.second)
    }

    fun kmeans(x: DoubleArray, n: Int, p: Int, k: Int, seed: Int = 42, nInit: Int = 10, maxIter: Int = 300): KMeansResult =
        kmeansL(x, n, p, k, seed.toLong(), nInit, maxIter)

    /** K-Means with a seed that may exceed an Int (as the doubles of Windows, used by GMM). */
    fun kmeansL(x: DoubleArray, n: Int, p: Int, k: Int, seed: Long, nInit: Int = 10, maxIter: Int = 300): KMeansResult {
        var best: KMeansResult? = null
        for (t in 0 until nInit) {
            val r = Rng(seedOf(seed * 1000003 + t * 7919L + 1))
            val o = lloyd(x, n, p, kpp(x, n, p, k, r), k, maxIter)
            if (best == null || o.inertia < best.inertia - 1e-12) best = o
        }
        return best!!
    }

    // ---------------------------------------------------------------- quality indices

    data class Quality(val inertia: Double, val ch: Double?, val db: Double?, val silhouette: Double?)

    internal fun sampleIdx(n: Int, cap: Int, seed: Int): IntArray {
        val idx = IntArray(n) { it }
        if (n <= cap) return idx
        val r = Rng(seedOf(seed.toLong() * 7 + 13))
        for (i in 0 until cap) { val j = i + floor(r.next() * (n - i)).toInt(); val t = idx[i]; idx[i] = idx[j]; idx[j] = t }
        return idx.copyOf(cap).also { it.sort() }
    }

    private fun silhouette(x: DoubleArray, n: Int, p: Int, lab: IntArray, k: Int, cap: Int, seed: Int): Double? {
        val id = sampleIdx(n, cap, seed); val m = id.size
        val nn = IntArray(k)
        for (i in 0 until m) nn[lab[id[i]]]++
        var tot = 0.0; var cnt = 0
        for (i in 0 until m) {
            val li = lab[id[i]]; val s = DoubleArray(k)
            for (j in 0 until m) {
                if (j == i) continue
                var sum = 0.0; val a = id[i] * p; val b = id[j] * p
                for (q in 0 until p) { val t = x[a + q] - x[b + q]; sum += t * t }
                s[lab[id[j]]] += sqrt(sum)
            }
            var sv = 0.0
            if (nn[li] > 1) {
                val a1 = s[li] / (nn[li] - 1); var b1 = Double.POSITIVE_INFINITY
                for (c in 0 until k) if (c != li && nn[c] > 0) { val mc = s[c] / nn[c]; if (mc < b1) b1 = mc }
                if (b1 < Double.POSITIVE_INFINITY) sv = (b1 - a1) / max(a1, b1)
            }
            tot += sv; cnt++
        }
        return if (cnt > 0) tot / cnt else null
    }

    fun quality(x: DoubleArray, n: Int, p: Int, lab: IntArray, k: Int, cap: Int = 3000, seed: Int = 42): Quality {
        val c = DoubleArray(k * p); val nn = IntArray(k)
        for (i in 0 until n) { nn[lab[i]]++; for (j in 0 until p) c[lab[i] * p + j] += x[i * p + j] }
        for (ci in 0 until k) if (nn[ci] > 0) for (j in 0 until p) c[ci * p + j] /= nn[ci].toDouble()
        val g = DoubleArray(p)
        for (i in 0 until n) for (j in 0 until p) g[j] += x[i * p + j] / n
        var w = 0.0; val sc = DoubleArray(k)
        for (i in 0 until n) { val dd = d2(x, i, c, lab[i], p); w += dd; sc[lab[i]] += sqrt(dd) }
        for (ci in 0 until k) if (nn[ci] > 0) sc[ci] /= nn[ci].toDouble()
        var b = 0.0
        for (ci in 0 until k) { var s = 0.0; for (j in 0 until p) { val t = c[ci * p + j] - g[j]; s += t * t }; b += nn[ci] * s }
        var db = 0.0; var used = 0
        for (ci in 0 until k) {
            if (nn[ci] == 0) continue
            var mx = 0.0
            for (j in 0 until k) {
                if (j == ci || nn[j] == 0) continue
                var s = 0.0; for (q in 0 until p) { val t = c[ci * p + q] - c[j * p + q]; s += t * t }
                val cd = sqrt(s)
                val r = if (cd > 0) (sc[ci] + sc[j]) / cd else Double.POSITIVE_INFINITY
                if (r > mx) mx = r
            }
            db += mx; used++
        }
        val nk = nn.count { it > 0 }
        return Quality(
            inertia = w,
            ch = if (nk > 1 && n > nk && w > 0) (b / (nk - 1)) / (w / (n - nk)) else null,
            db = if (used > 0) db / used else null,
            silhouette = silhouette(x, n, p, lab, k, cap, seed),
        )
    }

    // ---------------------------------------------------------------- PCA (class order)

    /** Eigen-decomposition of a symmetric matrix (cyclic Jacobi), sorted by decreasing value, sign fixed. */
    fun jacobi(a0: Array<DoubleArray>): List<Pair<Double, DoubleArray>> {
        val n = a0.size
        val a = Array(n) { a0[it].copyOf() }
        val v = Array(n) { i -> DoubleArray(n) { j -> if (i == j) 1.0 else 0.0 } }
        for (sweep in 0 until 100) {
            var off = 0.0
            for (i in 0 until n) for (j in i + 1 until n) off += a[i][j] * a[i][j]
            if (off < 1e-22) break
            for (p in 0 until n - 1) for (q in p + 1 until n) {
                if (abs(a[p][q]) < 1e-300) continue
                val th = (a[q][q] - a[p][p]) / (2 * a[p][q])
                val t = (if (th >= 0) 1.0 else -1.0) / (abs(th) + sqrt(th * th + 1))
                val c = 1 / sqrt(t * t + 1); val s = t * c
                for (k in 0 until n) { val akp = a[k][p]; val akq = a[k][q]; a[k][p] = c * akp - s * akq; a[k][q] = s * akp + c * akq }
                for (k in 0 until n) { val apk = a[p][k]; val aqk = a[q][k]; a[p][k] = c * apk - s * aqk; a[q][k] = s * apk + c * aqk }
                for (k in 0 until n) { val vkp = v[k][p]; val vkq = v[k][q]; v[k][p] = c * vkp - s * vkq; v[k][q] = s * vkp + c * vkq }
            }
        }
        return (0 until n).map { i -> a[i][i] to DoubleArray(n) { v[it][i] } }
            .sortedByDescending { it.first }
            .map { (value, vec) ->
                var big = 0.0; var b = 0
                vec.forEachIndexed { ix, x -> if (abs(x) > big) { big = abs(x); b = ix } }
                value to if (vec[b] < 0) DoubleArray(vec.size) { -vec[it] } else vec
            }
    }

    /** First principal component of the (normalised) columns, from their correlation matrix. */
    fun pc1(x: DoubleArray, n: Int, p: Int): DoubleArray {
        val m = DoubleArray(p)
        for (i in 0 until n) for (j in 0 until p) m[j] += x[i * p + j] / n
        val c = Array(p) { DoubleArray(p) }
        for (i in 0 until p) c[i][i] = 1.0
        for (i in 0 until p) for (j in i + 1 until p) {
            var sxy = 0.0; var sxx = 0.0; var syy = 0.0
            for (r in 0 until n) { val a = x[r * p + i] - m[i]; val b = x[r * p + j] - m[j]; sxy += a * b; sxx += a * a; syy += b * b }
            val v = if (n >= 3 && sxx > 0 && syy > 0) sxy / sqrt(sxx * syy) else 0.0
            c[i][j] = v; c[j][i] = v
        }
        return jacobi(c).first().second
    }

    // ---------------------------------------------------------------- results

    val PALETTE = listOf("#e6194b", "#3cb44b", "#4363d8", "#f58231", "#911eb4", "#46f0f0", "#f032e6", "#bcf60c", "#008080", "#9a6324", "#808000", "#000075")

    data class ClassStat(val code: String, val n: Int, val pct: Double, val thickness: Double, val med: List<Double>, val q1: List<Double>, val q3: List<Double>, val color: String)

    data class Classification(
        val dataset: Dataset,
        /** Class index (0-based) of each sample. */
        val labels: IntArray,
        val classes: List<ClassStat>,
        val quality: Quality?,
        /** Supervised only: class probability of the chosen class for each sample. */
        val confidence: DoubleArray? = null,
        val method: String,
        val details: List<String> = emptyList(),
        /** Density & modes / Bayes: typical (training) samples. */
        val typical: BooleanArray? = null,
        /** Density & modes: density of each sample relative to the highest peak. */
        val density: DoubleArray? = null,
        /** Short code used for the default curve name (EF_KM5, EF_GMM4…). */
        val tag: String = "EF",
    )

    internal fun classStats(ds: Dataset, lab: IntArray, k: Int, codes: List<String>, colors: List<String>): List<ClassStat> {
        val n = ds.n; val p = ds.p
        val nn = IntArray(k); for (l in lab) nn[l]++
        return (0 until k).map { c ->
            val q = (0 until p).map { j ->
                val s = stats(DoubleArray(nn[c]).also { arr -> var r = 0; for (i in 0 until n) if (lab[i] == c) arr[r++] = ds.raw[i * p + j] })
                val f = { v: Double? -> if (v == null) Double.NaN else if (ds.log10[j]) 10.0.pow(v) else v }
                Triple(f(s?.med), f(s?.q1), f(s?.q3))
            }
            ClassStat(codes[c], nn[c], nn[c] * 100.0 / n, nn[c] * ds.step, q.map { it.first }, q.map { it.second }, q.map { it.third }, colors[c])
        }
    }

    /** K-Means on the data set; classes ordered along PC1 and named UC1..UCk, as finalize() in Windows. */
    fun unsupervised(ds: Dataset, k: Int, seed: Int = 42, nInit: Int = 10): Classification {
        require(k in 2..12) { "k must be between 2 and 12." }
        require(ds.n >= k) { "Fewer samples than classes." }
        val o = kmeans(ds.x, ds.n, ds.p, k, seed, nInit)
        val v1 = pc1(ds.x, ds.n, ds.p)
        val sc = (0 until k).map { c -> var s = 0.0; for (j in 0 until ds.p) s += v1[j] * o.centers[c * ds.p + j]; s to c }.sortedBy { it.first }
        val map = IntArray(k); sc.forEachIndexed { r, q -> map[q.second] = r }
        val lab = IntArray(ds.n) { map[o.lab[it]] }
        val q = quality(ds.x, ds.n, ds.p, lab, k, 3000, seed)
        return Classification(ds, lab, classStats(ds, lab, k, (1..k).map { "UC$it" }, (0 until k).map { PALETTE[it % PALETTE.size] }), q, method = "K-Means (k = $k)")
    }

    /** Silhouette, Davies–Bouldin and Calinski–Harabasz for k = [kmin]..[kmax] (to choose k). */
    fun scan(ds: Dataset, kmin: Int = 2, kmax: Int = 8, seed: Int = 42, nInit: Int = 5): List<Pair<Int, Quality>> =
        (kmin..min(kmax, ds.n - 1)).map { k ->
            val o = kmeans(ds.x, ds.n, ds.p, k, seed, nInit)
            k to quality(ds.x, ds.n, ds.p, o.lab, k, 3000, seed)
        }

    // ---------------------------------------------------------------- Random Forest

    class Tree(val feat: IntArray, val thr: DoubleArray, val left: IntArray, val right: IntArray, val value: DoubleArray)

    class Forest(val k: Int, val p: Int, val trees: List<Tree>, val importance: DoubleArray, val oobAccuracy: Double?, val oobBalanced: Double?, val oobRecall: List<Double?>, val nUsed: Int)

    internal fun makeEdges(x: DoubleArray, n: Int, p: Int, maxBins: Int, seed: Int): List<DoubleArray> {
        val id = sampleIdx(n, 20000, seed); val m = id.size
        return (0 until p).map { j ->
            val v = DoubleArray(m) { x[id[it] * p + j] }.also { it.sort() }
            val e = ArrayList<Double>()
            for (b in 1 until maxBins) { val q = v[min(m - 1, floor(b.toDouble() * m / maxBins).toInt())]; if (e.isEmpty() || q > e.last()) e += q }
            if (e.isNotEmpty() && e.last() >= v[m - 1]) e.removeAt(e.size - 1)
            e.toDoubleArray()
        }
    }

    internal fun binData(x: DoubleArray, n: Int, p: Int, edges: List<DoubleArray>): ByteArray {
        val b = ByteArray(n * p)
        for (j in 0 until p) {
            val e = edges[j]; val ne = e.size
            for (i in 0 until n) {
                val v = x[i * p + j]; var lo = 0; var hi = ne
                while (lo < hi) { val md = (lo + hi) ushr 1; if (v <= e[md]) hi = md else lo = md + 1 }
                b[i * p + j] = lo.toByte()
            }
        }
        return b
    }

    private fun pickFeatures(p: Int, mtry: Int, r: Rng): IntArray {
        val a = IntArray(p) { it }
        for (j in 0 until mtry) { val k = j + floor(r.next() * (p - j)).toInt(); val t = a[j]; a[j] = a[k]; a[k] = t }
        return a.copyOf(mtry)
    }

    private class Node(val id: Int, val idx: IntArray, val d: Int)

    private fun growClass(b: ByteArray, p: Int, y: IntArray, w: DoubleArray, idx0: IntArray, k: Int, edges: List<DoubleArray>, maxDepth: Int, minLeaf: Int, mtry: Int, r: Rng, imp: DoubleArray): Tree {
        val feat = arrayListOf(-1); val thr = arrayListOf(0.0); val left = arrayListOf(-1); val right = arrayListOf(-1)
        val value = ArrayList<Double>(); repeat(k) { value += 0.0 }
        val stack = ArrayDeque<Node>(); stack.addLast(Node(0, idx0, 0))
        var nid = 1
        val nbMax = edges.maxOf { it.size + 1 }
        val hist = DoubleArray(nbMax * k); val cnt = IntArray(nbMax)
        while (stack.isNotEmpty()) {
            val nd = stack.removeLast(); val idx = nd.idx; val m = idx.size
            val tot = DoubleArray(k); var wsum = 0.0
            for (i in 0 until m) { tot[y[idx[i]]] += w[idx[i]]; wsum += w[idx[i]] }
            for (c in 0 until k) value[nd.id * k + c] = if (wsum > 0) tot[c] / wsum else 1.0 / k
            val pure = tot.count { it > 0 }
            if (nd.d >= maxDepth || m < 2 * minLeaf || pure <= 1) continue
            var sq0 = 0.0; for (c in 0 until k) sq0 += tot[c] * tot[c]
            val base = sq0 / wsum
            var bestG = 1e-12; var bf = -1; var bb = -1
            for (j in pickFeatures(p, mtry, r)) {
                val nb = edges[j].size + 1
                if (nb < 2) continue
                java.util.Arrays.fill(hist, 0, nb * k, 0.0); java.util.Arrays.fill(cnt, 0, nb, 0)
                for (i in 0 until m) { val s = idx[i]; val bi = b[s * p + j].toInt() and 0xFF; hist[bi * k + y[s]] += w[s]; cnt[bi]++ }
                val l = DoubleArray(k); var wl = 0.0; var nl = 0
                for (bin in 0 until nb - 1) {
                    for (c in 0 until k) { l[c] += hist[bin * k + c]; wl += hist[bin * k + c] }
                    nl += cnt[bin]
                    if (nl < minLeaf || m - nl < minLeaf || wl <= 0 || wsum - wl <= 0) continue
                    var sl = 0.0; var sr = 0.0
                    for (c in 0 until k) { sl += l[c] * l[c]; val rr = tot[c] - l[c]; sr += rr * rr }
                    val g = sl / wl + sr / (wsum - wl) - base
                    if (g > bestG) { bestG = g; bf = j; bb = bin }
                }
            }
            if (bf < 0) continue
            imp[bf] += bestG
            val li = ArrayList<Int>(); val ri = ArrayList<Int>()
            for (i in 0 until m) { if ((b[idx[i] * p + bf].toInt() and 0xFF) <= bb) li += idx[i] else ri += idx[i] }
            val a = nid++; val c2 = nid++
            repeat(2) { feat += -1; thr += 0.0; left += -1; right += -1; repeat(k) { value += 0.0 } }
            feat[nd.id] = bf; thr[nd.id] = edges[bf][bb]; left[nd.id] = a; right[nd.id] = c2
            stack.addLast(Node(a, li.toIntArray(), nd.d + 1)); stack.addLast(Node(c2, ri.toIntArray(), nd.d + 1))
        }
        return Tree(feat.toIntArray(), thr.toDoubleArray(), left.toIntArray(), right.toIntArray(), value.toDoubleArray())
    }

    internal fun leafOf(t: Tree, x: DoubleArray, o: Int): Int {
        var nd = 0
        while (t.feat[nd] >= 0) nd = if (x[o + t.feat[nd]] <= t.thr[nd]) t.left[nd] else t.right[nd]
        return nd
    }

    internal fun stratSample(y: IntArray, k: Int, cap: Int, seed: Int): IntArray {
        val n = y.size
        if (n <= cap) return IntArray(n) { it }
        val by = List(k) { ArrayList<Int>() }
        for (i in 0 until n) by[y[i]] += i
        val r = Rng(seedOf(seed.toLong() * 31 + 7))
        val out = ArrayList<Int>()
        for (c in 0 until k) {
            val a = by[c]
            val q = max(min(a.size, 200), (a.size.toDouble() * cap / n).roundToInt())
            for (i in 0 until a.size - 1) { val j = i + floor(r.next() * (a.size - i)).toInt(); val t = a[i]; a[i] = a[j]; a[j] = t }
            for (i in 0 until min(q, a.size)) out += a[i]
        }
        return out.sorted().toIntArray()
    }

    /** Random Forest of Windows (rf): bootstrap, Gini on 64 bins, balanced class weights, OOB score. */
    fun trainForest(x: DoubleArray, n: Int, p: Int, y: IntArray, k: Int, nTrees: Int = 100, maxDepth: Int = 14, minLeaf: Int = 5, mtry0: Int = 0, seed: Int = 42, maxTrain: Int = 20000, balanced: Boolean = true): Forest {
        val idx = stratSample(y, k, maxTrain, seed); val m = idx.size
        val xs = DoubleArray(m * p); val ys = IntArray(m)
        for (i in 0 until m) { ys[i] = y[idx[i]]; for (j in 0 until p) xs[i * p + j] = x[idx[i] * p + j] }
        val cnt0 = DoubleArray(k); for (v in ys) cnt0[v]++
        val nz = cnt0.count { it > 0 }
        val cw = DoubleArray(k) { c -> if (!balanced) 1.0 else if (cnt0[c] > 0) m / (nz * cnt0[c]) else 0.0 }
        val edges = makeEdges(xs, m, p, 64, seed)
        val b = binData(xs, m, p, edges)
        val w = DoubleArray(m) { cw[ys[it]] }
        val r = Rng(seedOf(seed.toLong() * 977 + 3))
        val mtry = if (mtry0 > 0) min(p, mtry0) else max(1, sqrt(p.toDouble()).roundToInt())
        val oobP = DoubleArray(m * k); val oobN = IntArray(m)
        val imp = DoubleArray(p)
        val trees = ArrayList<Tree>()
        repeat(nTrees) {
            val cnt = IntArray(m)
            for (i in 0 until m) cnt[floor(r.next() * m).toInt()]++
            val tr = ArrayList<Int>(); val ww = DoubleArray(m); val oob = ArrayList<Int>()
            for (i in 0 until m) { if (cnt[i] > 0) { tr += i; ww[i] = cnt[i] * w[i] } else oob += i }
            val t = growClass(b, p, ys, ww, tr.toIntArray(), k, edges, maxDepth, minLeaf, mtry, r, imp)
            trees += t
            for (i in oob) { val nd = leafOf(t, xs, i * p); oobN[i]++; for (c in 0 until k) oobP[i * k + c] += t.value[nd * k + c] }
        }
        val oy = ArrayList<Int>(); val op = ArrayList<Int>()
        for (i in 0 until m) if (oobN[i] > 0) {
            var best = 0; var bv = -1.0
            for (c in 0 until k) if (oobP[i * k + c] > bv) { bv = oobP[i * k + c]; best = c }
            oy += ys[i]; op += best
        }
        val tp = DoubleArray(k); val nk = DoubleArray(k); var ok = 0
        for (i in oy.indices) { nk[oy[i]]++; if (op[i] == oy[i]) { tp[oy[i]]++; ok++ } }
        val recall = (0 until k).map { c -> if (nk[c] > 0) tp[c] / nk[c] else null }
        val rc = recall.filterNotNull()
        val tot = imp.sum()
        return Forest(
            k, p, trees, DoubleArray(p) { if (tot > 0) imp[it] / tot else 0.0 },
            if (oy.isNotEmpty()) ok.toDouble() / oy.size else null,
            if (rc.isNotEmpty()) rc.average() else null, recall, m,
        )
    }

    /** Class probabilities (n × k): mean of the leaf frequencies of all trees. */
    fun predict(f: Forest, x: DoubleArray, n: Int): DoubleArray {
        val k = f.k; val pr = DoubleArray(n * k)
        for (t in f.trees) for (i in 0 until n) { val nd = leafOf(t, x, i * f.p); for (c in 0 until k) pr[i * k + c] += t.value[nd * k + c] }
        for (i in pr.indices) pr[i] /= f.trees.size
        return pr
    }

    /**
     * Supervised electrofacies: trains a Random Forest on the samples that
     * carry a label (core facies or a discrete facies curve) and classifies
     * every sample of the interval.
     */
    fun supervised(ds: Dataset, labels: Array<String?>, nTrees: Int = 100, seed: Int = 42): Pair<Classification, Forest> {
        require(labels.size == ds.n)
        val names = labels.filterNotNull().filter { it.isNotBlank() }.distinct().sorted()
        require(names.size >= 2) { "At least two facies are needed in the training samples (found ${names.size})." }
        val rows = (0 until ds.n).filter { labels[it] != null && labels[it]!!.isNotBlank() }
        require(rows.size >= 10) { "Too few labelled samples (${rows.size})." }
        val p = ds.p
        val xt = DoubleArray(rows.size * p) { val r = rows[it / p]; ds.x[r * p + it % p] }
        val yt = IntArray(rows.size) { names.indexOf(labels[rows[it]]) }
        val f = trainForest(xt, rows.size, p, yt, names.size, nTrees = nTrees, seed = seed)
        val pr = predict(f, ds.x, ds.n)
        val k = names.size
        val lab = IntArray(ds.n); val conf = DoubleArray(ds.n)
        for (i in 0 until ds.n) {
            var b = 0; var bv = -1.0
            for (c in 0 until k) if (pr[i * k + c] > bv) { bv = pr[i * k + c]; b = c }
            lab[i] = b; conf[i] = bv
        }
        val details = buildList {
            add("Trained on ${rows.size} labelled samples (${f.nUsed} used), $nTrees trees.")
            f.oobBalanced?.let { add("Out-of-bag balanced accuracy: %.2f (accuracy %.2f).".format(it, f.oobAccuracy ?: Double.NaN)) }
            add("Importance: " + ds.keys.indices.sortedByDescending { f.importance[it] }.joinToString(", ") { "${ds.keys[it]} %.0f %%".format(f.importance[it] * 100) })
        }
        val cls = Classification(ds, lab, classStats(ds, lab, k, names, (0 until k).map { PALETTE[it % PALETTE.size] }), null, conf, "Random Forest", details)
        return cls to f
    }

    /** Labels of the data-set samples from core descriptions: facies of the bed at each depth. */
    fun labelsFromBeds(ds: Dataset, intervals: List<Triple<Double, Double, String>>): Array<String?> =
        Array(ds.n) { i -> val z = ds.depth[i]; intervals.firstOrNull { z >= it.first && z < it.second }?.third?.trim()?.takeIf { it.isNotEmpty() } }

    /** Labels from a discrete curve (e.g. FACIES): nearest sample within half a step, formatted as an integer code. */
    fun labelsFromCurve(ds: Dataset, c: Curve): Array<String?> = Array(ds.n) { i ->
        val v = c.valueNear(ds.depth[i], max(ds.step / 2, 0.01))
        sentinel(v)?.let { if (it == Math.rint(it)) it.toLong().toString() else "%.2f".format(it) }
    }
}
