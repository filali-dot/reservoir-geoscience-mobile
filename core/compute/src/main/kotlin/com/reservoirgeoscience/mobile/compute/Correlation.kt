package com.reservoirgeoscience.mobile.compute

import com.reservoirgeoscience.mobile.model.Curve
import com.reservoirgeoscience.mobile.model.Top
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Well correlation logic, ported from the "WELL CORRELATION view" of the
 * Windows software: default curve scales, datum (absolute MD or flattened on a
 * top), automatic depth range from the shown tops, depth grid step, coded
 * facies blocks and the thickness between successive tops.
 */
object Correlation {

    /** Default scales (left value, right value) by curve name, as in Windows. */
    val DEFAULT_SCALES: Map<String, Pair<Double, Double>> = mapOf(
        "GR" to (0.0 to 150.0), "CGR" to (0.0 to 150.0), "SGR" to (0.0 to 150.0),
        "RHOB" to (1.95 to 2.95),
        "NEUTRON" to (0.45 to -0.15), "NPHI" to (0.45 to -0.15),
        "DT" to (140.0 to 40.0), "DTC" to (140.0 to 40.0),
        "PHIE" to (0.3 to 0.0), "PHIT" to (0.3 to 0.0), "PHIE_T" to (0.3 to 0.0),
        "CALI" to (6.0 to 16.0),
    )
    private val RESISTIVITY = Regex("^(RT|RES|ILD|LLD|LLS|MSFL|AT\\d*|RLA\\d*|RXO)", RegexOption.IGNORE_CASE)
    val NAMED_COLORS = mapOf(
        "GR" to "#2e7d32", "CGR" to "#7cb342", "SGR" to "#558b2f",
        "RHOB" to "#c0392b", "NEUTRON" to "#2c6fbb", "DT" to "#8e44ad",
    )
    val PALETTE = listOf("#2e7d32", "#c0392b", "#2c6fbb", "#8e44ad", "#d35400", "#16a085", "#7f8c8d", "#b7950b")

    /**
     * Coded facies legend of the Windows software (Petrel "Settings for Facies",
     * codes 0 to 28): code to (name, colour).
     */
    val FACIES_LEGEND: Map<Int, Pair<String, String>> = listOf(
        "Famennian clay" to "#0000FF", "Intra-reservoir clay" to "#00FFFF", "Radioactive clay" to "#6495ED",
        "More clayey sandstone" to "#FFA500", "Uncompacted / clayey sandstone" to "#FF0000", "Compact / clean sandstone" to "#FFFF00",
        "Chlorite sandstone" to "#7CFC00", "Carbonate clay" to "#FF00FF", "Clayey heteroliths 1" to "#2E8B57",
        "Clayey heteroliths 2" to "#0000FF", "Clayey sandstone 1" to "#FF8C00", "Clays 1" to "#800000",
        "Clays 2" to "#7FFF00", "Chloritic sandstone" to "#FF00FF", "Clean sandstone" to "#FFFF00",
        "Clean sandstone, more porous" to "#FF0000", "Clayey sandstone 2" to "#FFB6C1", "Clays / iron-oxide heteroliths" to "#5F9EA0",
        "Porous sandstone" to "#FFFF00", "Very porous sandstone" to "#FF0000", "Compact sandstone" to "#0000FF",
        "Silty sandstone" to "#FF8C00", "Illitic clayey sandstone" to "#7FFF00", "Mixed clayey sandstone" to "#00FFFF",
        "Silty clays" to "#D3D3D3", "Mixed clays" to "#A52A2A", "Illitic clays" to "#008000",
        "Anhydritic silts" to "#FF00FF", "Halite" to "#DDA0DD",
    ).mapIndexed { i, p -> i to p }.toMap()

    /** Curves drawn as coloured blocks: Petrel coded facies (FACIES_*) and mobile electrofacies (EF_*). */
    fun isCoded(name: String): Boolean = name.startsWith("FACIES_", ignoreCase = true) || name.startsWith("EF_", ignoreCase = true)

    fun isResistivity(name: String): Boolean = RESISTIVITY.containsMatchIn(name)

    /** Short track title of a coded curve, as in Windows (FACIES_DEV_OK → DEV). */
    fun shortName(name: String): String =
        name.replace(Regex("^FACIES_", RegexOption.IGNORE_CASE), "").replace(Regex("_OK$", RegexOption.IGNORE_CASE), "").take(8)

    /** Colour of a facies code: Windows legend for FACIES_*, electrofacies palette for EF_* (classes 1..k). */
    fun codeColor(curveName: String, code: Int): String =
        if (curveName.startsWith("EF_", ignoreCase = true)) ElectrofaciesML.PALETTE[Math.floorMod(code - 1, ElectrofaciesML.PALETTE.size)]
        else FACIES_LEGEND[code]?.second ?: "#bdbdbd"

    fun codeName(curveName: String, code: Int): String =
        if (curveName.startsWith("EF_", ignoreCase = true)) "Class $code" else FACIES_LEGEND[code]?.first ?: "Code $code"

    enum class Fill { NONE, LEFT, RIGHT }

    data class Scale(val left: Double, val right: Double, val log: Boolean, val color: String, val fill: Fill = Fill.NONE)

    /** Windows pct(): value at floor(p·(n−1)) of the sorted values. */
    fun percentile(sorted: DoubleArray, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        return sorted[min(sorted.size - 1, max(0, floor(p * (sorted.size - 1)).toInt()))]
    }

    private fun round4(v: Double): Double = if (v == 0.0 || v.isNaN()) v else "%.4g".format(java.util.Locale.ROOT, v).toDouble()

    /**
     * Default scale of a log curve: Windows table, else 0.2–2000 log for
     * resistivities, else P1–P99 of every third sample of the shown wells.
     * [index] is the curve's position among the scaled curves (palette colour).
     */
    fun defaultScale(name: String, index: Int, curves: List<Curve>): Scale {
        val u = name.uppercase()
        val res = isResistivity(name)
        val range = DEFAULT_SCALES[u] ?: if (res) 0.2 to 2000.0 else {
            val v = ArrayList<Double>()
            for (c in curves) {
                var i = 0
                while (i < c.size) { val x = c.values[i]; if (!x.isNaN() && x.isFinite()) v += x; i += 3 }
            }
            val s = v.toDoubleArray().also { it.sort() }
            val lo = percentile(s, 0.01)
            var hi = percentile(s, 0.99)
            if (hi <= lo) hi = lo + 1
            lo to hi
        }
        return Scale(round4(range.first), round4(range.second), res, NAMED_COLORS[u] ?: PALETTE[index % PALETTE.size])
    }

    data class TopName(val name: String, val wells: Int, val color: String?, val minDepth: Double)

    /** Union of the tops of the given wells, sorted by shallowest depth, with the number of wells that have each. */
    fun topNames(wells: List<List<Top>>): List<TopName> {
        val m = LinkedHashMap<String, TopName>()
        for (tops in wells) for (t in tops.sortedBy { it.depth }) {
            val o = m[t.name]
            m[t.name] = if (o == null) TopName(t.name, 1, t.color, t.depth) else o.copy(wells = o.wells + 1, minDepth = min(o.minDepth, t.depth))
        }
        return m.values.sortedBy { it.minDepth }
    }

    /** Reference depth of a well: 0 for absolute MD (datum null), the datum top's MD when flattened, null if the well lacks it. */
    fun reference(tops: List<Top>, datum: String?): Double? =
        if (datum == null) 0.0 else tops.firstOrNull { it.name == datum }?.depth

    /**
     * Automatic display range (Windows autoFit): shown tops of all wells ±25 m,
     * rounded to 5 m; falls back to the curve depth ranges, then to 0–1000.
     * Each entry is (reference, tops, depth range of the first curve or null).
     */
    fun autoFit(wells: List<Triple<Double, List<Top>, ClosedFloatingPointRange<Double>?>>, shown: Set<String>): Pair<Double, Double> {
        var mn = 1e9
        var mx = -1e9
        for ((r, tops, _) in wells) for (t in tops) if (t.name in shown) { mn = min(mn, t.depth - r); mx = max(mx, t.depth - r) }
        if (mn > mx) for ((r, _, cr) in wells) if (cr != null) { mn = min(mn, cr.start - r); mx = max(mx, cr.endInclusive - r) }
        if (mn > mx) { mn = 0.0; mx = 1000.0 }
        return floor((mn - 25) / 5) * 5 to ceil((mx + 25) / 5) * 5
    }

    /** Depth grid step: the first of 5, 10, 20, 25, 50, 100, 200 m that is at least [minPx] pixels apart. */
    fun gridStep(pxPerMetre: Double, minPx: Double = 38.0): Int =
        listOf(5, 10, 20, 25, 50, 100, 200).firstOrNull { it * pxPerMetre >= minPx } ?: 200

    data class Block(val top: Double, val base: Double, val code: Int)

    /**
     * Runs of equal codes of a coded curve between [from] and [to] (MD), each
     * widened by half a sample step, as in Windows.
     */
    fun blocks(c: Curve, from: Double, to: Double): List<Block> {
        val d = c.depths
        val v = c.values
        val n = d.size
        if (n == 0) return emptyList()
        val st = if (n > 1) (d[n - 1] - d[0]) / (n - 1) else 0.15
        val out = ArrayList<Block>()
        var a = 0
        while (a < n && d[a] < from) a++
        a = max(0, a - 1)
        while (a < n && d[a] <= to) {
            val x = v[a]
            if (x.isNaN()) { a++; continue }
            var e = a
            while (e + 1 < n && v[e + 1] == x && d[e + 1] <= to) e++
            out += Block(d[a] - st / 2, d[e] + st / 2, Math.round(x).toInt())
            a = e + 1
        }
        return out
    }

    data class Interval(val top: String, val base: String?, val topMd: Double, val baseMd: Double?, val thickness: Double?)

    /** Thickness between successive shown tops of a well (MD difference), as in the Windows tops table. */
    fun intervals(tops: List<Top>, shown: Set<String>): List<Interval> {
        val s = tops.filter { it.name in shown }.sortedBy { it.depth }
        return s.mapIndexed { i, t ->
            val nx = s.getOrNull(i + 1)
            Interval(t.name, nx?.name, t.depth, nx?.depth, nx?.let { it.depth - t.depth })
        }
    }
}
