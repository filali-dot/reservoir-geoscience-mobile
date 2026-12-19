package com.reservoirgeoscience.mobile.compute

import com.reservoirgeoscience.mobile.model.Curve

/** One screen row of a decimated curve: the min and max value found in a depth bin. */
data class DepthBin(val depth: Double, val min: Double, val max: Double)

/**
 * Min/max decimation for drawing: a curve of 13 000 samples shown on 2 000
 * pixel rows keeps every spike but only draws one vertical segment per row.
 */
object Decimation {

    fun minMax(curve: Curve, top: Double, base: Double, bins: Int): List<DepthBin> {
        require(bins > 0 && base > top)
        val mins = DoubleArray(bins) { Double.NaN }
        val maxs = DoubleArray(bins) { Double.NaN }
        val step = (base - top) / bins
        val d = curve.depths
        var i = firstIndexAtOrAfter(d, top)
        while (i < d.size && d[i] <= base) {
            val v = curve.values[i]
            if (!v.isNaN()) {
                val b = ((d[i] - top) / step).toInt().coerceIn(0, bins - 1)
                if (mins[b].isNaN() || v < mins[b]) mins[b] = v
                if (maxs[b].isNaN() || v > maxs[b]) maxs[b] = v
            }
            i++
        }
        return (0 until bins).filter { !mins[it].isNaN() }
            .map { DepthBin(top + (it + 0.5) * step, mins[it], maxs[it]) }
    }

    private fun firstIndexAtOrAfter(d: DoubleArray, depth: Double): Int {
        var lo = 0
        var hi = d.size
        while (lo < hi) {
            val m = (lo + hi) ushr 1
            if (d[m] < depth) lo = m + 1 else hi = m
        }
        return lo
    }
}
