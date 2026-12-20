package com.reservoirgeoscience.mobile.compute

import com.reservoirgeoscience.mobile.compute.ElectrofaciesML.Classification
import com.reservoirgeoscience.mobile.compute.ElectrofaciesML.Dataset
import com.reservoirgeoscience.mobile.compute.ElectrofaciesML.Rng
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The other clustering methods of the Windows "Unsupervised Learning" tab
 * (Clustering sub-tab): Gaussian mixture (EM, diagonal or full covariance),
 * Fuzzy C-Means and hierarchical clustering with Ward's criterion. Same
 * algorithms, seeds and class order (along PC1) as in Windows.
 */
object Clustering {

    enum class Algo(val label: String, val tag: String) {
        KMEANS("K-Means", "KM"), GMM("Gaussian mixture (GMM)", "GMM"), FCM("Fuzzy C-Means", "FCM"), WARD("Hierarchical (Ward)", "WARD"),
    }

    class Raw(
        val lab: IntArray,
        val centers: DoubleArray,
        val prob: DoubleArray? = null,
        val conf: DoubleArray? = null,
        val details: List<String> = emptyList(),
    )

    // ------------------------------------------------------------ GMM

    private fun chol(s: DoubleArray, o: Int, p: Int): DoubleArray? {
        val l = DoubleArray(p * p)
        for (i in 0 until p) for (j in 0..i) {
            var v = s[o + i * p + j]
            for (q in 0 until j) v -= l[i * p + q] * l[j * p + q]
            if (i == j) { if (v <= 1e-14) return null; l[i * p + i] = sqrt(v) } else l[i * p + j] = v / l[j * p + j]
        }
        return l
    }

    class GmmResult(val lab: IntArray, val prob: DoubleArray, val conf: DoubleArray, val w: DoubleArray, val m: DoubleArray, val ll: Double, val bic: Double, val aic: Double)

    private fun gmmOnce(x: DoubleArray, n: Int, p: Int, k: Int, full: Boolean, seed: Long, maxIter: Int, reg: Double): GmmResult? {
        val init = ElectrofaciesML.kmeansL(x, n, p, k, seed, 3, 100)
        val w = DoubleArray(k); val m = DoubleArray(k * p); val v = DoubleArray(k * p * p); val r = DoubleArray(n * k)
        for (i in 0 until n) r[i * k + init.lab[i]] = 1.0
        val lc = arrayOfNulls<DoubleArray>(k); val ldet = DoubleArray(k)
        fun mstep(): Boolean {
            for (c in 0 until k) {
                var nk = 0.0
                for (i in 0 until n) nk += r[i * k + c]
                nk = max(nk, 1e-10); w[c] = nk / n
                for (j in 0 until p) { var s = 0.0; for (i in 0 until n) s += r[i * k + c] * x[i * p + j]; m[c * p + j] = s / nk }
                for (j in 0 until p) {
                    val qa = if (!full) j else 0; val qb = if (!full) j + 1 else p
                    for (q in qa until qb) {
                        var s2 = 0.0
                        for (i in 0 until n) s2 += r[i * k + c] * (x[i * p + j] - m[c * p + j]) * (x[i * p + q] - m[c * p + q])
                        v[c * p * p + j * p + q] = s2 / nk + if (j == q) reg else 0.0
                    }
                }
                val o = c * p * p
                if (!full) {
                    val l = DoubleArray(p * p); var ld = 0.0
                    for (j in 0 until p) { l[j * p + j] = sqrt(v[o + j * p + j]); ld += ln(v[o + j * p + j]) }
                    lc[c] = l; ldet[c] = ld
                } else {
                    var rr = reg
                    var l = chol(v, o, p)
                    while (l == null && rr < 1) { rr = rr * 10 + 1e-9; for (j in 0 until p) v[o + j * p + j] += rr; l = chol(v, o, p) }
                    if (l == null) return false
                    lc[c] = l
                    var ld2 = 0.0; for (j in 0 until p) ld2 += 2 * ln(l[j * p + j]); ldet[c] = ld2
                }
            }
            return true
        }
        val z = DoubleArray(p); val lp = DoubleArray(k)
        fun estep(): Double {
            var tot = 0.0
            for (i in 0 until n) {
                for (c in 0 until k) {
                    val l = lc[c]!!; var md = 0.0
                    for (j in 0 until p) { var s = x[i * p + j] - m[c * p + j]; for (q in 0 until j) s -= l[j * p + q] * z[q]; z[j] = s / l[j * p + j]; md += z[j] * z[j] }
                    lp[c] = ln(w[c]) - 0.5 * (p * ln(2 * PI) + ldet[c] + md)
                }
                var mx = Double.NEGATIVE_INFINITY
                for (c in 0 until k) if (lp[c] > mx) mx = lp[c]
                var sm = 0.0; for (c in 0 until k) sm += exp(lp[c] - mx)
                val lse = mx + ln(sm); tot += lse
                for (c in 0 until k) r[i * k + c] = exp(lp[c] - lse)
            }
            return tot
        }
        if (!mstep()) return null
        var ll = Double.NEGATIVE_INFINITY
        for (it in 0 until maxIter) {
            val nl = estep()
            if (abs(nl - ll) < 1e-7 * n) { ll = nl; break }
            ll = nl
            if (!mstep()) return null
        }
        ll = estep()
        val lab = IntArray(n); val conf = DoubleArray(n)
        for (i in 0 until n) { var b = 0; var bv = -1.0; for (c in 0 until k) if (r[i * k + c] > bv) { bv = r[i * k + c]; b = c }; lab[i] = b; conf[i] = bv }
        val npar = (k - 1) + k * p + if (!full) k * p else k * p * (p + 1) / 2
        return GmmResult(lab, r, conf, w, m, ll, -2 * ll + npar * ln(n.toDouble()), -2 * ll + 2 * npar)
    }

    fun gmm(x: DoubleArray, n: Int, p: Int, k: Int, full: Boolean, seed: Int, nInit: Int = 3, maxIter: Int = 300): GmmResult? {
        var best: GmmResult? = null
        for (t in 0 until nInit) {
            val o = gmmOnce(x, n, p, k, full, seed.toLong() * 1000003 + t * 131 + 1, maxIter, 1e-6)
            if (o != null && (best == null || o.ll > best.ll)) best = o
        }
        return best
    }

    // ------------------------------------------------------------ Fuzzy C-Means

    class FcmResult(val lab: IntArray, val u: DoubleArray, val conf: DoubleArray, val c: DoubleArray, val obj: Double, val pc: Double)

    private fun fcmOnce(x: DoubleArray, n: Int, p: Int, k: Int, m: Double, seed: Long, maxIter: Int, tol: Double): FcmResult {
        val r = Rng(seed.toInt())
        val c = ElectrofaciesML.kpp(x, n, p, k, r)
        val u = DoubleArray(n * k); val e = 2 / (m - 1)
        var obj = 0.0
        val d = DoubleArray(k)
        for (it in 0 until maxIter) {
            var dm = 0.0; obj = 0.0
            for (i in 0 until n) {
                var dz = -1
                for (cc in 0 until k) { d[cc] = ElectrofaciesML.d2(x, i, c, cc, p); if (d[cc] < 1e-24) dz = cc }
                for (cc in 0 until k) {
                    val nu = if (dz >= 0) { if (cc == dz) 1.0 else 0.0 } else { var s = 0.0; for (j in 0 until k) s += (d[cc] / d[j]).pow(e / 2); 1 / s }
                    val df = abs(nu - u[i * k + cc]); if (df > dm) dm = df
                    u[i * k + cc] = nu; obj += nu.pow(m) * d[cc]
                }
            }
            val nn = DoubleArray(k); val s = DoubleArray(k * p)
            for (i in 0 until n) for (cc in 0 until k) { val ww = u[i * k + cc].pow(m); nn[cc] += ww; for (j in 0 until p) s[cc * p + j] += ww * x[i * p + j] }
            for (cc in 0 until k) if (nn[cc] > 0) for (j in 0 until p) c[cc * p + j] = s[cc * p + j] / nn[cc]
            if (dm < tol && it > 0) break
        }
        val lab = IntArray(n); val conf = DoubleArray(n); var pc = 0.0
        for (i in 0 until n) { var b = 0; var bv = -1.0; for (cc in 0 until k) { pc += u[i * k + cc] * u[i * k + cc]; if (u[i * k + cc] > bv) { bv = u[i * k + cc]; b = cc } }; lab[i] = b; conf[i] = bv }
        return FcmResult(lab, u, conf, c, obj, pc / n)
    }

    fun fcm(x: DoubleArray, n: Int, p: Int, k: Int, m: Double = 2.0, seed: Int = 42, nInit: Int = 5, maxIter: Int = 300): FcmResult {
        var best: FcmResult? = null
        for (t in 0 until nInit) {
            val o = fcmOnce(x, n, p, k, m, seed.toLong() * 1000003 + t * 977 + 1, maxIter, 1e-5)
            if (best == null || o.obj < best.obj) best = o
        }
        return best!!
    }

    // ------------------------------------------------------------ Ward

    /** Merges of Ward's agglomerative clustering (Lance–Williams), as triples (lo, hi, cost). */
    fun ward(x: DoubleArray, n: Int, p: Int): List<Triple<Int, Int, Double>> {
        val d = DoubleArray(n * n); val sz = DoubleArray(n) { 1.0 }; val act = BooleanArray(n) { true }
        for (i in 0 until n) for (j in i + 1 until n) { var s = 0.0; for (q in 0 until p) { val t = x[i * p + q] - x[j * p + q]; s += t * t }; d[i * n + j] = 0.5 * s; d[j * n + i] = 0.5 * s }
        val nn = IntArray(n); val nd = DoubleArray(n)
        val merges = ArrayList<Triple<Int, Int, Double>>(n)
        fun renn(a: Int) {
            var b = -1; var bd = Double.POSITIVE_INFINITY
            for (c in 0 until n) { if (c == a || !act[c]) continue; val v = d[a * n + c]; if (v < bd) { bd = v; b = c } }
            nn[a] = b; nd[a] = bd
        }
        for (i in 0 until n) renn(i)
        for (step in 0 until n - 1) {
            var a = -1; var bd = Double.POSITIVE_INFINITY
            for (i in 0 until n) if (act[i] && nd[i] < bd) { bd = nd[i]; a = i }
            val b = nn[a]; val lo = min(a, b); val hi = max(a, b)
            merges += Triple(lo, hi, bd)
            val nl = sz[lo]; val nh = sz[hi]
            for (c in 0 until n) {
                if (!act[c] || c == lo || c == hi) continue
                val nc = sz[c]
                val v = ((nc + nl) * d[c * n + lo] + (nc + nh) * d[c * n + hi] - nc * d[lo * n + hi]) / (nc + nl + nh)
                d[c * n + lo] = v; d[lo * n + c] = v
            }
            sz[lo] = nl + nh; act[hi] = false
            renn(lo)
            for (i in 0 until n) {
                if (!act[i] || i == lo) continue
                if (nn[i] == lo || nn[i] == hi) renn(i) else if (d[i * n + lo] < nd[i]) { nd[i] = d[i * n + lo]; nn[i] = lo }
            }
        }
        return merges
    }

    fun cutTree(merges: List<Triple<Int, Int, Double>>, n: Int, k: Int): IntArray {
        val par = IntArray(n) { it }
        fun f(x0: Int): Int { var x = x0; while (par[x] != x) { par[x] = par[par[x]]; x = par[x] }; return x }
        for (i in 0 until n - k) { val a = f(merges[i].first); val b = f(merges[i].second); par[b] = a }
        val id = HashMap<Int, Int>(); val lab = IntArray(n)
        for (i in 0 until n) { val r = f(i); lab[i] = id.getOrPut(r) { id.size } }
        return lab
    }

    fun centroids(x: DoubleArray, n: Int, p: Int, lab: IntArray, k: Int): DoubleArray {
        val c = DoubleArray(k * p); val nn = IntArray(k)
        for (i in 0 until n) { nn[lab[i]]++; for (j in 0 until p) c[lab[i] * p + j] += x[i * p + j] }
        for (cc in 0 until k) if (nn[cc] > 0) for (j in 0 until p) c[cc * p + j] /= nn[cc].toDouble()
        return c
    }

    /** Ward on at most [cap] samples (reproducible subsample), the others attached to the nearest centroid. */
    fun wardLabels(x: DoubleArray, n: Int, p: Int, k: Int, cap: Int = 2000, seed: Int = 42): Raw {
        var idx: IntArray? = null
        var xs = x; var ns = n
        if (n > cap) {
            idx = ElectrofaciesML.sampleIdx(n, cap, seed)
            xs = DoubleArray(idx.size * p).also { a -> for (i in idx.indices) for (q in 0 until p) a[i * p + q] = x[idx[i] * p + q] }
            ns = idx.size
        }
        val lab = cutTree(ward(xs, ns, p), ns, k)
        val full: IntArray
        if (idx != null) {
            val cn = centroids(xs, ns, p, lab, k)
            full = IntArray(n); val isS = BooleanArray(n)
            for (i in 0 until ns) { full[idx[i]] = lab[i]; isS[idx[i]] = true }
            for (i in 0 until n) if (!isS[i]) {
                var b = 0; var bd = Double.POSITIVE_INFINITY
                for (c in 0 until k) { val dd = ElectrofaciesML.d2(x, i, cn, c, p); if (dd < bd) { bd = dd; b = c } }
                full[i] = b
            }
        } else full = lab
        return Raw(full, centroids(x, n, p, full, k), details = if (idx != null) listOf("Tree built on ${idx.size} samples; the others are attached to the nearest centroid.") else emptyList())
    }

    // ------------------------------------------------------------ one run, as runOne() + finalize() in Windows

    fun run(ds: Dataset, algo: Algo, k: Int, seed: Int = 42, nInit: Int = 10, fullCov: Boolean = false, m: Double = 2.0, wardCap: Int = 2000): Classification {
        require(k in 2..15) { "k must be between 2 and 15." }
        require(ds.n >= 20) { "Too few samples (${ds.n})." }
        val x = ds.x; val n = ds.n; val p = ds.p
        val raw: Raw = when (algo) {
            Algo.KMEANS -> ElectrofaciesML.kmeans(x, n, p, k, seed, nInit).let { Raw(it.lab, it.centers) }
            Algo.GMM -> {
                val o = gmm(x, n, p, k, fullCov, seed, min(nInit, 5)) ?: error("GMM: singular covariance with k=$k (reduce k or use the diagonal covariance).")
                Raw(o.lab, o.m, o.prob, o.conf, listOf("Log-likelihood %.1f · BIC %.1f · AIC %.1f".format(o.ll, o.bic, o.aic)))
            }
            Algo.FCM -> fcm(x, n, p, k, m, seed, min(nInit, 10)).let { Raw(it.lab, it.c, it.u, it.conf, listOf("Objective %.2f · partition coefficient %.3f (1 = crisp)".format(it.obj, it.pc))) }
            Algo.WARD -> wardLabels(x, n, p, k, wardCap, seed)
        }
        return finalize(ds, raw, k, keepOrder = false, method = "${algo.label} (k = $k)", tag = "EF_${algo.tag}$k", seed = seed)
    }

    /** Orders the classes along PC1 (unless [keepOrder]) and builds the result. */
    fun finalize(
        ds: Dataset, raw: Raw, k: Int, keepOrder: Boolean, method: String, tag: String, seed: Int = 42,
        names: List<String?>? = null, typical: BooleanArray? = null, density: DoubleArray? = null, quality: Boolean = true, extra: List<String> = emptyList(),
    ): Classification {
        val n = ds.n; val p = ds.p
        val v1 = ElectrofaciesML.pc1(ds.x, n, p)
        val sc = (0 until k).map { c -> var s = 0.0; for (j in 0 until p) s += v1[j] * raw.centers[c * p + j]; s to c }
        val ord = if (keepOrder) sc else sc.sortedBy { it.first }
        val map = IntArray(k); val inv = IntArray(k)
        ord.forEachIndexed { r, q -> map[q.second] = r; inv[r] = q.second }
        val lab = IntArray(n) { map[raw.lab[it]] }
        val q = if (quality) ElectrofaciesML.quality(ds.x, n, p, lab, k, 3000, seed) else null
        val codes = (0 until k).map { c -> val nm = names?.getOrNull(inv[c])?.takeIf { it.isNotBlank() }; if (nm != null) "UC${c + 1} $nm" else "UC${c + 1}" }
        val stats = ElectrofaciesML.classStats(ds, lab, k, codes, (0 until k).map { ElectrofaciesML.PALETTE[it % ElectrofaciesML.PALETTE.size] })
        return Classification(ds, lab, stats, q, raw.conf, method, raw.details + extra, typical, density, tag)
    }
}
