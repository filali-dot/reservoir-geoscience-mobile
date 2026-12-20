package com.reservoirgeoscience.mobile.compute

import com.reservoirgeoscience.mobile.model.Curve
import kotlin.math.log10
import kotlin.math.sqrt

/** One crossplot point: X and Y values at a depth, with an optional colour value. */
data class XPoint(val depth: Double, val x: Double, val y: Double, val z: Double = Double.NaN)

/** Least-squares line Y = a + b·X and Pearson r (regr in the Windows software). */
data class Regression(
    val n: Int,
    val r: Double = Double.NaN,
    val intercept: Double = Double.NaN,
    val slope: Double = Double.NaN,
    /** Why there is no line: "n < 5" or "no variation"; null when the fit exists. */
    val notAvailable: String? = null,
) {
    val r2: Double get() = r * r

    /** Equation as written by the Windows software, e.g. "DT = 52.1 + 0.312 · GR". */
    fun equation(xName: String, yName: String, logX: Boolean, logY: Boolean): String {
        if (notAvailable != null) return "N/A"
        fun f(v: Double) = "%.3g".format(v)
        val yl = if (logY) "log10($yName)" else yName
        val xl = if (logX) "log10($xName)" else xName
        return "$yl = ${f(intercept)} ${if (slope < 0) "−" else "+"} ${f(kotlin.math.abs(slope))} · $xl"
    }
}

/** Common crossplots, with the X and Y curve-name candidates. */
enum class CrossplotPreset(val title: String, val x: List<String>, val y: List<String>) {
    GR_DT("GR – DT", CurveAliases.GR + CurveAliases.GR_EXTRA, listOf("DT", "DTC", "DTCO", "AC")),
    GR_NPHI("GR – NPHI", CurveAliases.GR + CurveAliases.GR_EXTRA, CurveAliases.NPHI + CurveAliases.NPHI_EXTRA),
    GR_RHOB("GR – RHOB", CurveAliases.GR + CurveAliases.GR_EXTRA, CurveAliases.RHOB + CurveAliases.RHOB_EXTRA),
    DT_NPHI("DT – NPHI", listOf("DT", "DTC", "DTCO", "AC"), CurveAliases.NPHI + CurveAliases.NPHI_EXTRA),
    NPHI_RHOB("NPHI – RHOB", CurveAliases.NPHI + CurveAliases.NPHI_EXTRA, CurveAliases.RHOB + CurveAliases.RHOB_EXTRA),
}

object Crossplot {

    /**
     * Pairs two curves by depth as the Windows software does: every X sample in
     * [top, base] takes the Y (and Z) sample nearest in depth, within 0.5 m.
     * Points without both X and Y are dropped.
     */
    fun pair(x: Curve, y: Curve, z: Curve? = null, top: Double? = null, base: Double? = null): List<XPoint> {
        val out = ArrayList<XPoint>(x.size)
        for (i in 0 until x.size) {
            val d = x.depths[i]
            if (top != null && d < top) continue
            if (base != null && d > base) continue
            val xv = x.values[i]
            if (!xv.isFinite()) continue
            val yv = y.valueNear(d)
            if (!yv.isFinite()) continue
            out += XPoint(d, xv, yv, z?.valueNear(d) ?: Double.NaN)
        }
        return out
    }

    /** Least squares Y on X on the plotted points; on log10 values for log axes (non-positive values dropped). */
    fun regression(points: List<XPoint>, logX: Boolean = false, logY: Boolean = false): Regression {
        val xs = ArrayList<Double>(points.size)
        val ys = ArrayList<Double>(points.size)
        for (p in points) {
            if (logX && p.x <= 0) continue
            if (logY && p.y <= 0) continue
            val x = if (logX) log10(p.x) else p.x
            val y = if (logY) log10(p.y) else p.y
            if (x.isFinite() && y.isFinite()) { xs += x; ys += y }
        }
        val n = xs.size
        if (n < 5) return Regression(n, notAvailable = "n < 5")
        val mx = xs.average()
        val my = ys.average()
        var sxx = 0.0; var syy = 0.0; var sxy = 0.0
        for (i in 0 until n) {
            val dx = xs[i] - mx; val dy = ys[i] - my
            sxx += dx * dx; syy += dy * dy; sxy += dx * dy
        }
        if (!(sxx > 0) || !(syy > 0)) return Regression(n, notAvailable = "no variation")
        val b = sxy / sxx
        return Regression(n, r = sxy / sqrt(sxx * syy), intercept = my - b * mx, slope = b)
    }

    /** Axis range from the 1st to the 99th percentile, so a few spikes do not flatten the cloud. */
    fun robustRange(values: List<Double>, positiveOnly: Boolean = false): ClosedFloatingPointRange<Double>? {
        val v = values.filter { it.isFinite() && (!positiveOnly || it > 0) }.sorted()
        if (v.isEmpty()) return null
        val lo = v[(v.size * 0.01).toInt().coerceIn(0, v.size - 1)]
        val hi = v[(v.size * 0.99).toInt().coerceIn(0, v.size - 1)]
        return if (hi > lo) lo..hi else (lo - 1)..(hi + 1)
    }
}
