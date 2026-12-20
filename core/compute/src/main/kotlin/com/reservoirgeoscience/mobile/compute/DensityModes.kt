package com.reservoirgeoscience.mobile.compute

import com.reservoirgeoscience.mobile.compute.ElectrofaciesML.Classification
import com.reservoirgeoscience.mobile.compute.ElectrofaciesML.Dataset
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * "Density & modes (EasyTrace-style)" of the Windows Unsupervised Learning
 * tab: kernel density of the samples in the standardised log space, mode
 * mapping by mean shift, peaks chosen by the user, classes built from the
 * typical samples of the chosen peaks. Ported from estimateDens() and
 * buildClasses() of RESERVOIR-GEOSCIENCE_ML phase 13 (float storage kept so
 * that the same data give the same peaks).
 */
object DensityModes {

    enum class Kernel(val label: String) { EPAN("Epanechnikov"), GAUSS("Gaussian") }

    /** Standardised data (population sd), stored in floats as in Windows. */
    class Zp(val z: FloatArray, val mu: DoubleArray, val sd: DoubleArray)

    fun zp(ds: Dataset): Zp {
        val n = ds.n; val p = ds.p; val x = ds.x
        val mu = DoubleArray(p); val sd = DoubleArray(p)
        for (j in 0 until p) {
            var s = 0.0; var s2 = 0.0
            for (i in 0 until n) { val v = x[i * p + j]; s += v; s2 += v * v }
            mu[j] = s / n; sd[j] = sqrt(max(1e-12, s2 / n - mu[j] * mu[j]))
        }
        val z = FloatArray(n * p)
        for (i in 0 until n) for (j in 0 until p) z[i * p + j] = ((x[i * p + j] - mu[j]) / sd[j]).toFloat()
        return Zp(z, mu, sd)
    }

    /** Suggested smoothing: normal reference × 1.5 (Epanechnikov) or × 0.7 (Gaussian). */
    fun hSuggest(m: Int, p: Int, kern: Kernel): Double {
        val hg = (4.0 / (p + 2)).pow(1.0 / (p + 4)) * m.toDouble().pow(-1.0 / (p + 4))
        return if (kern == Kernel.EPAN) 1.5 * hg else 0.7 * hg
    }

    fun densRange(q: FloatArray, sx: FloatArray, m: Int, p: Int, h: Double, kern: Kernel, a: Int, b: Int, out: FloatArray) {
        val h2 = h * h; val inv = 1 / h2; val r2 = if (kern == Kernel.EPAN) h2 else 12.25 * h2
        for (i in a until b) {
            var s = 0.0; val qo = i * p
            for (j in 0 until m) {
                var d = 0.0; val so = j * p
                for (qq in 0 until p) { val t = q[qo + qq].toDouble() - sx[so + qq]; d += t * t; if (d > r2) break }
                if (d <= r2) s += if (kern == Kernel.EPAN) 1 - d * inv else exp(-0.5 * d * inv)
            }
            out[i] = (s / m).toFloat()
        }
    }

    fun shiftRange(sx: FloatArray, m: Int, p: Int, h: Double, kern: Kernel, a: Int, b: Int, out: FloatArray) {
        val inv = 1 / (h * h); val r2 = if (kern == Kernel.EPAN) h * h else 12.25 * h * h; val tol = 1e-6 * h * h
        val x = DoubleArray(p); val nx = DoubleArray(p)
        for (i in a until b) {
            for (q in 0 until p) x[q] = sx[i * p + q].toDouble()
            for (it in 0 until 40) {
                var wt = 0.0
                for (q in 0 until p) nx[q] = 0.0
                for (j in 0 until m) {
                    var d = 0.0; val so = j * p
                    for (q in 0 until p) { val t = x[q] - sx[so + q]; d += t * t; if (d > r2) break }
                    if (d <= r2) { val w = if (kern == Kernel.EPAN) 1 - d * inv else exp(-0.5 * d * inv); wt += w; for (q in 0 until p) nx[q] += w * sx[so + q] }
                }
                if (wt <= 0) break
                var mv = 0.0
                for (q in 0 until p) { nx[q] /= wt; val dd = nx[q] - x[q]; mv += dd * dd; x[q] = nx[q] }
                if (mv < tol) break
            }
            for (q in 0 until p) out[i * p + q] = x[q].toFloat()
        }
    }

    class Mode(val c: DoubleArray, val mem: MutableList<Int>, val peak: Float) {
        var pos = 0.0
        /** Peak density relative to the highest one. */
        var pk = 0.0
        var id = 0
    }

    class Estimate(
        val n: Int, val p: Int, val m: Int, val idx: IntArray,
        val sx: FloatArray, val raw: FloatArray, val dS: FloatArray, val mx: Float,
        val modes: List<Mode>, val dropped: Int,
        val h: Double, val h2: Double, val kern: Kernel, val cap: Int, val seed: Int, val keys: List<String>,
    )

    /** estimateDens(): density on a reproducible subsample, mean shift, peaks ordered along PC1. */
    fun estimate(ds: Dataset, h: Double, h2: Double, kern: Kernel = Kernel.EPAN, cap: Int = 2000, seed: Int = 42, progress: (String) -> Unit = {}): Estimate {
        val n = ds.n; val p = ds.p
        val z = zp(ds).z
        val idx = ElectrofaciesML.sampleIdx(n, cap, seed); val m = idx.size
        val sx = FloatArray(m * p); val raw = FloatArray(m * p)
        for (i in 0 until m) for (j in 0 until p) { sx[i * p + j] = z[idx[i] * p + j]; raw[i * p + j] = ds.raw[idx[i] * p + j].toFloat() }
        val dS = FloatArray(m); val mp = FloatArray(m * p)
        val ch1 = max(5, (2e7 / (m * p)).toInt())
        var a = 0
        while (a < m) { val b = minOf(m, a + ch1); densRange(sx, sx, m, p, h, kern, a, b, dS); a = b; progress("Density… ${(a * 50.0 / m).roundToInt()} %") }
        val ch2 = max(2, (2e7 / (m * p * 12)).toInt())
        a = 0
        while (a < m) { val b = minOf(m, a + ch2); shiftRange(sx, m, p, h2, kern, a, b, mp); a = b; progress("Mode mapping… ${50 + (a * 50.0 / m).roundToInt()} %") }
        var mx = 0f
        for (i in 0 until m) if (dS[i] > mx) mx = dS[i]
        require(mx > 0) { "Density is zero everywhere: increase the smoothing parameter h." }
        val ord = (0 until m).sortedByDescending { dS[it] }
        val modes = ArrayList<Mode>()
        val tol2 = (0.35 * h2).pow(2)
        for (s in ord) {
            var best = -1; var bd = tol2
            for (mi in modes.indices) {
                var d = 0.0
                for (q in 0 until p) { val t = mp[s * p + q] - modes[mi].c[q]; d += t * t }
                if (d < bd) { bd = d; best = mi }
            }
            if (best < 0) modes += Mode(DoubleArray(p) { mp[s * p + it].toDouble() }, mutableListOf(s), dS[s]) else modes[best].mem += s
        }
        val minN = max(5, (m * 0.005).roundToInt())
        val kept = modes.filter { it.mem.size >= minN }
        val v1 = ElectrofaciesML.pc1(DoubleArray(m * p) { sx[it].toDouble() }, m, p)
        for (md in kept) { var s = 0.0; for (q in 0 until p) s += v1[q] * md.c[q]; md.pos = s; md.pk = md.peak.toDouble() / mx.toDouble() }
        val sorted = kept.sortedBy { it.pos }
        sorted.forEachIndexed { i, md -> md.id = i }
        return Estimate(n, p, m, idx, sx, raw, dS, mx, sorted, modes.size - kept.size, h, h2, kern, cap, seed, ds.keys)
    }

    /** Peaks pre-selected after an estimate: at least [minPct] % of the samples and [peakMin] × the highest density. */
    fun preselect(e: Estimate, minPct: Double = 1.0, peakMin: Double = 0.25): Set<Int> =
        e.modes.filter { it.mem.size >= minPct / 100 * e.m && it.pk >= peakMin }.map { it.id }.toSet()

    /** Typical samples of a peak: density ≥ τ × peak density (all members if none). */
    fun trainMem(md: Mode, e: Estimate, tau: Double): List<Int> {
        val t = md.mem.filter { e.dS[it] >= tau * md.peak }
        return t.ifEmpty { md.mem }
    }

    /**
     * buildClasses(): the typical samples of the chosen peaks define the
     * classes; every sample goes to the nearest class centre (standardised
     * space). Class order = peak order.
     */
    fun buildClasses(ds: Dataset, e: Estimate, chosen: List<Mode>, tau: Double, names: List<String?>, progress: (String) -> Unit = {}): Classification {
        val n = ds.n; val p = ds.p; val k = chosen.size; val m = e.m
        require(k >= 2) { "Select at least 2 peaks." }
        val z = zp(ds).z
        val dAll = FloatArray(n)
        val ch = max(20, (2e7 / (m * p)).toInt())
        var a = 0
        while (a < n) { val b = minOf(n, a + ch); densRange(z, e.sx, m, p, e.h, e.kern, a, b, dAll); a = b; progress("Typical samples… ${(a * 100.0 / n).roundToInt()} %") }
        val cz = DoubleArray(k * p)
        chosen.forEachIndexed { r, md ->
            val tm = trainMem(md, e, tau)
            for (j in 0 until p) { var s = 0.0; for (sx in tm) s += e.sx[sx * p + j]; cz[r * p + j] = s / tm.size }
        }
        val lab = IntArray(n); val typ = BooleanArray(n)
        val all = e.modes
        for (i in 0 until n) {
            var best = 0; var bd = Double.POSITIVE_INFINITY
            for (c in 0 until k) { var d = 0.0; for (j in 0 until p) { val t = z[i * p + j] - cz[c * p + j]; d += t * t }; if (d < bd) { bd = d; best = c } }
            lab[i] = best
            var bm = -1; var bmd = Double.POSITIVE_INFINITY
            for (mi in all.indices) { var d2 = 0.0; val cc = all[mi].c; for (j in 0 until p) { val t2 = z[i * p + j] - cc[j]; d2 += t2 * t2 }; if (d2 < bmd) { bmd = d2; bm = mi } }
            if (bm >= 0 && all[bm] === chosen[best] && dAll[i] >= tau * chosen[best].peak) typ[i] = true
        }
        val c = DoubleArray(k * p); val cnt = IntArray(k)
        for (i in 0 until n) if (typ[i]) { cnt[lab[i]]++; for (j in 0 until p) c[lab[i] * p + j] += ds.x[i * p + j] }
        for (cc in 0 until k) {
            if (cnt[cc] == 0) for (i in 0 until n) if (lab[i] == cc) { cnt[cc]++; for (j in 0 until p) c[cc * p + j] += ds.x[i * p + j] }
            for (j in 0 until p) c[cc * p + j] /= max(1, cnt[cc]).toDouble()
        }
        val rel = DoubleArray(n) { dAll[it].toDouble() / e.mx.toDouble() }
        val nTyp = typ.count { it }
        val extra = listOf(
            "Kernel ${e.kern.label} · h = %.3f · h₂ = %.3f · τ = %.2f × peak density".format(e.h, e.h2, tau),
            "Peaks found / used: ${e.modes.size} / $k · typical (training) samples: $nTyp of $n",
            "Statistical classes built from density peaks (EasyTrace-style), NOT facies; not validated.",
        )
        return Clustering.finalize(
            ds, Clustering.Raw(lab, c), k, keepOrder = true, method = "Density modes (k = $k)", tag = "EF_KDE$k", seed = e.seed,
            names = names, typical = typ, density = rel, extra = extra,
        )
    }
}
