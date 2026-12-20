package com.reservoirgeoscience.mobile.compute

import com.reservoirgeoscience.mobile.model.WellLocation
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Map helpers ported from the "Geoscience Intelligence" map of the Windows
 * software: local coordinates in km, inverse-distance interpolation (power 2
 * by default), drawing limited to the hull of the wells enlarged by 12 %,
 * blue-to-red colour scale and the leave-one-out check.
 */
object MapGrid {

    data class P(val x: Double, val y: Double)
    data class Coords(val points: List<P?>, val mixed: Boolean)

    /** X/Y in metres → km; wells with only lat/lon placed with a local equirectangular projection (as Windows). */
    fun coords(locs: List<WellLocation?>): Coords {
        val pts = locs.map { l -> val x = l?.x; val y = l?.y; if (x != null && y != null) P(x / 1000, y / 1000) else null }.toMutableList()
        val need = locs.indices.any { pts[it] == null && locs[it]?.latitude != null && locs[it]?.longitude != null }
        var mixed = false
        if (need) {
            val la = locs.mapNotNull { it?.latitude }
            val la0 = if (la.isEmpty()) 0.0 else la.average()
            mixed = pts.any { it != null }
            locs.forEachIndexed { i, l ->
                val lat = l?.latitude
                val lon = l?.longitude
                if (pts[i] == null && lat != null && lon != null) pts[i] = P(lon * 111.32 * cos(Math.toRadians(la0)), lat * 110.57)
            }
        }
        return Coords(pts, mixed)
    }

    data class V(val x: Double, val y: Double, val v: Double)

    fun idw(pts: List<V>, x: Double, y: Double, power: Double = 2.0): Double {
        var s = 0.0
        var w = 0.0
        for (p in pts) {
            val d = hypot(x - p.x, y - p.y)
            if (d < 1e-9) return p.v
            val q = 1 / d.pow(power)
            s += q * p.v; w += q
        }
        return s / w
    }

    /** Convex hull (monotone chain), counter-clockwise. */
    fun hull(input: List<P>): List<P> {
        val p = input.sortedWith(compareBy<P>({ it.x }, { it.y }))
        if (p.size < 3) return p
        fun cr(o: P, a: P, b: P) = (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
        val lo = ArrayList<P>()
        for (q in p) { while (lo.size >= 2 && cr(lo[lo.size - 2], lo[lo.size - 1], q) <= 0) lo.removeAt(lo.size - 1); lo += q }
        val up = ArrayList<P>()
        for (q in p.reversed()) { while (up.size >= 2 && cr(up[up.size - 2], up[up.size - 1], q) <= 0) up.removeAt(up.size - 1); up += q }
        lo.removeAt(lo.size - 1); up.removeAt(up.size - 1)
        return lo + up
    }

    /** Hull enlarged by [factor] around its vertex centroid (Windows: 1.12). */
    fun enlarge(h: List<P>, factor: Double = 1.12): List<P> {
        if (h.isEmpty()) return h
        val cx = h.sumOf { it.x } / h.size
        val cy = h.sumOf { it.y } / h.size
        return h.map { P(cx + (it.x - cx) * factor, cy + (it.y - cy) * factor) }
    }

    fun inside(h: List<P>, x: Double, y: Double): Boolean {
        var c = false
        var j = h.size - 1
        for (i in h.indices) {
            if ((h[i].y > y) != (h[j].y > y) && x < (h[j].x - h[i].x) * (y - h[i].y) / (h[j].y - h[i].y) + h[i].x) c = !c
            j = i
        }
        return c
    }

    private val RAMP = arrayOf(intArrayOf(49, 54, 149), intArrayOf(69, 117, 180), intArrayOf(171, 217, 233), intArrayOf(254, 224, 144), intArrayOf(244, 109, 67), intArrayOf(165, 0, 38))

    /** Windows col(t): blue (low) to red (high), as an ARGB int. */
    fun color(t: Double): Int {
        val p = t.coerceIn(0.0, 0.9999) * (RAMP.size - 1)
        val i = floor(p).toInt()
        val r = p - i
        val c = IntArray(3) { k -> (RAMP[i][k] + (RAMP[i + 1][k] - RAMP[i][k]) * r).roundToInt() }
        return (0xFF shl 24) or (c[0] shl 16) or (c[1] shl 8) or c[2]
    }

    data class Grid(val x0: Double, val y0: Double, val dx: Double, val dy: Double, val n: Int, val values: Array<Double?>)

    /** Frame of the map (Windows: wells extent + 20 % of the larger side). */
    data class Frame(val x0: Double, val x1: Double, val y0: Double, val y1: Double) {
        val span: Double get() = max(x1 - x0, y1 - y0)
    }

    fun frame(pts: List<P>): Frame {
        val x0 = pts.minOf { it.x }; val x1 = pts.maxOf { it.x }
        val y0 = pts.minOf { it.y }; val y1 = pts.maxOf { it.y }
        val pad = max(max(x1 - x0, y1 - y0), 1.0) * .2
        return Frame(x0 - pad, x1 + pad, y0 - pad, y1 + pad)
    }

    /** IDW on an n×n grid of cell centres, only inside the enlarged hull (null outside). */
    fun grid(pts: List<V>, f: Frame, n: Int = 50, power: Double = 2.0): Grid? {
        val h = hull(pts.map { P(it.x, it.y) })
        if (pts.size < 3 || h.size < 3) return null
        val hb = enlarge(h)
        val dx = (f.x1 - f.x0) / n
        val dy = (f.y1 - f.y0) / n
        val v = arrayOfNulls<Double>(n * n)
        for (i in 0 until n) for (j in 0 until n) {
            val gx = f.x0 + (i + .5) * dx
            val gy = f.y0 + (j + .5) * dy
            if (inside(hb, gx, gy)) v[i + n * j] = idw(pts, gx, gy, power)
        }
        return Grid(f.x0, f.y0, dx, dy, n, v)
    }

    data class Loo(val rmseIdw: Double, val rmseMean: Double) {
        val skill: Double get() = 1 - rmseIdw / rmseMean
    }

    /** Leave-one-out: each well predicted from the others by IDW and by their mean (needs 4 wells). */
    fun leaveOneOut(pts: List<V>, power: Double = 2.0): Loo? {
        if (pts.size < 4) return null
        var e1 = 0.0
        var e2 = 0.0
        pts.forEachIndexed { i, p ->
            val o = pts.filterIndexed { k, _ -> k != i }
            e1 += (idw(o, p.x, p.y, power) - p.v).pow(2)
            e2 += (o.sumOf { it.v } / o.size - p.v).pow(2)
        }
        return Loo(sqrt(e1 / pts.size), sqrt(e2 / pts.size))
    }

    /** Scale bar length in km (Windows: 10^floor(log10(span/3))). */
    fun scaleBarKm(span: Double): Double = 10.0.pow(floor(log10(max(span, 1e-6) / 3)))

    fun minMax(vs: List<Double>): Pair<Double, Double> = vs.min() to vs.max()
}
