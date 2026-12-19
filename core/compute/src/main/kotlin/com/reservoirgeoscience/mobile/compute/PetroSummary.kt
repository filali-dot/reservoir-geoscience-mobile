package com.reservoirgeoscience.mobile.compute

import com.reservoirgeoscience.mobile.model.Curve
import com.reservoirgeoscience.mobile.model.Top
import kotlin.math.floor

/** A depth interval for the summary table: the whole interval or one zone between two tops. */
data class Zone(val name: String, val top: Double, val base: Double)

/** Net-pay summary of one zone (geoSum in the Windows software). Thicknesses in metres. */
data class ZoneSummary(
    val zone: Zone,
    val samples: Int,
    val gross: Double,
    val net: Double,
    val pay: Double,
    /** Net-weighted averages; NaN when there is no net (or no pay for Sw). */
    val avgVsh: Double,
    val avgPhie: Double,
    val avgSwPay: Double,
) {
    val netToGross: Double get() = if (gross > 0) net / gross else Double.NaN
}

object PetroSummary {

    /** Sample thickness: half the distance to the two neighbours, as in geoCalc (R.dz). */
    fun sampleThickness(depths: DoubleArray): DoubleArray {
        val n = depths.size
        return DoubleArray(n) { j ->
            if (n < 2) 0.0
            else (depths[minOf(j + 1, n - 1)] - depths[maxOf(j - 1, 0)]) / (if (j == 0 || j == n - 1) 1 else 2)
        }
    }

    /** "Whole interval" then one zone per top, down to the next top (geoZones). */
    fun zones(result: PetroResult, tops: List<Top>): List<Zone> {
        val d = result.depths
        if (d.isEmpty()) return emptyList()
        val lo = d.first()
        val hi = d.last() + 1e-6
        val out = mutableListOf(Zone("Whole interval", lo, hi))
        val sorted = tops.sortedBy { it.depth }
        sorted.forEachIndexed { i, t ->
            val a = maxOf(t.depth, lo)
            val b = if (i + 1 < sorted.size) sorted[i + 1].depth else hi
            if (b > lo && a < hi && b > a) out += Zone(t.name, a, minOf(b, hi))
        }
        return out
    }

    fun summarize(result: PetroResult, zone: Zone): ZoneSummary {
        val dz = sampleThickness(result.depths)
        var n = 0
        var gross = 0.0; var net = 0.0; var pay = 0.0
        var vsh = 0.0; var phie = 0.0; var sw = 0.0; var wn = 0.0; var wp = 0.0
        for (j in result.depths.indices) {
            val d = result.depths[j]
            if (d < zone.top || d >= zone.base) continue
            val z = dz[j]
            if (!(z > 0)) continue
            n++; gross += z
            if (result.net[j]) { net += z; vsh += z * result.vsh[j]; phie += z * result.phie[j]; wn += z }
            if (result.pay[j]) { pay += z; sw += z * result.sw[j]; wp += z }
        }
        return ZoneSummary(
            zone, n, gross, net, pay,
            if (wn > 0) vsh / wn else Double.NaN,
            if (wn > 0) phie / wn else Double.NaN,
            if (wp > 0) sw / wp else Double.NaN,
        )
    }

    /** GR clean / shale = P5 / P95 of the gamma-ray values, rounded to 0.1 (button "autogr"). */
    fun grCleanShale(gr: Curve): Pair<Double, Double>? {
        val v = gr.values.filter { it.isFinite() }.sorted()
        if (v.size < 5) return null
        fun r(x: Double) = Math.round(x * 10) / 10.0
        return r(v[floor(v.size * 0.05).toInt()]) to r(v[floor(v.size * 0.95).toInt()])
    }
}
