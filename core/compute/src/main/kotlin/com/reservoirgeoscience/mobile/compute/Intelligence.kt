package com.reservoirgeoscience.mobile.compute

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * GEOSCIENCE INTELLIGENCE, lot A of the Windows software (exploratory,
 * read-only): data readiness per well, reservoir-property summary from the
 * measured plugs, facies / lithology proportions per well. Nothing is written
 * into the project and nothing is interpreted.
 */
object Intelligence {

    class CurveIn(val name: String, val unit: String, val depths: DoubleArray, val values: DoubleArray)
    class Plug(val d: Double, val phi: Double?, val k: Double?)
    /** One row of an imported core-analysis table (meta.xtab): depth, porosity as given, its unit, permeability. */
    class TabRow(val d: Double, val phiRaw: Double?, val phiUnit: String, val k: Double?)
    class BedIn(val tCm: Double, val fac: String, val lith: List<Pair<String, Int>>)
    class CoreIn(val plugs: List<Plug>, val table: List<TabRow>, val beds: List<BedIn>)

    class WellIn(
        val name: String, val x: Double?, val y: Double?, val lat: Double?, val lon: Double?, val kb: Double?, val tdmd: Double?,
        val curves: List<CurveIn>, val cores: List<CoreIn>,
    )

    class CurveSum(val n: String, val u: String, val nv: Int, val len: Int, val d0: Double?, val d1: Double?, val mx: Double, val mn: Double, val top: Int, val gt: Int)

    class WellSum(
        val name: String, val ex: Boolean, val x: Double?, val y: Double?, val lat: Double?, val lon: Double?, val kb: Double?, val tdmd: Double?,
        val curves: List<CurveSum>, val src: String, val nplug: Int, val n: Int, val d0: Double?, val d1: Double?,
        val phi: Double?, val phiMin: Double?, val phiMax: Double?, val k: Double?, val nk: Int,
        val nb: Int, val nf: Int, val fac: Map<String, Double>, val facT: Double, val lith: Map<String, Double>, val lithT: Double,
        val flags: List<String>,
    ) {
        val logged: Pair<Double, Double>? get() {
            val a = curves.mapNotNull { it.d0 }.minOrNull() ?: return null
            val b = curves.mapNotNull { it.d1 }.maxOrNull() ?: return null
            return a to b
        }
    }

    /** Number shown with [p] significant digits, as f() in Windows. */
    fun f(v: Double?, p: Int = 4): String {
        if (v == null || !v.isFinite()) return "—"
        val bd = java.math.BigDecimal(v).round(java.math.MathContext(p)).stripTrailingZeros()
        return if (abs(bd.toDouble()) >= 1e21) bd.toString() else bd.toPlainString()
    }

    private val RE_RHO = Regex("^(rhob|rhoz|den|rho)", RegexOption.IGNORE_CASE)
    private val RE_RES = Regex("^(at\\d|ild|lld|lls|rt|r\\d\\dt|ait|res)", RegexOption.IGNORE_CASE)
    private val RE_CORE = Regex("perm|poros|^k$|^phi|core", RegexOption.IGNORE_CASE)

    fun summarize(w: WellIn): WellSum {
        val plug = w.cores.flatMap { it.plugs }
        val tab = w.cores.flatMap { it.table }
        var nb = 0; var nf = 0
        val fc = LinkedHashMap<String, Double>(); var ft = 0.0
        val lc = LinkedHashMap<String, Double>(); var lt = 0.0
        for (c in w.cores) {
            val dsc = c.beds.size > 1 || c.beds.any { it.fac.isNotBlank() }
            for (b in c.beds) {
                nb++
                if (!dsc) continue
                val t = (if (b.tCm > 0) b.tCm else 0.0) / 100
                val fk = b.fac.trim()
                if (fk.isNotEmpty()) { nf++; fc[fk] = (fc[fk] ?: 0.0) + t; ft += t }
                val ls = b.lith.filter { it.first.isNotEmpty() }
                val sp = ls.sumOf { if (it.second > 0) it.second else 0 }.toDouble()
                if (ls.isNotEmpty() && t > 0) ls.forEachIndexed { i, l ->
                    val p = if (sp > 0) (if (l.second > 0) l.second else 0) / sp else if (i == 0) 1.0 else 0.0
                    if (p > 0) { lc[l.first] = (lc[l.first] ?: 0.0) + t * p; lt += t * p }
                }
            }
        }
        val useT = tab.size > plug.size
        val src = if (useT) "Imported table" else "Plug file (log panel)"
        var ph: List<Double>
        if (useT) {
            ph = tab.mapNotNull { r -> r.phiRaw?.let { a -> if (r.phiUnit == "%") a else if (r.phiUnit == "v/v") a * 100 else null } }
            if (ph.isEmpty()) {
                ph = tab.mapNotNull { it.phiRaw }
                val pc2 = (ph + -1.0).max() > 1.5
                ph = ph.map { if (pc2) it else it * 100 }
            }
        } else {
            ph = plug.mapNotNull { it.phi }
            if (ph.isNotEmpty()) { val pc = (ph + -1.0).max() > 1.5; ph = ph.map { if (pc) it else it * 100 } }
        }
        val ks = (if (useT) tab.map { it.k } else plug.map { it.k }).filterNotNull().filter { it > 0 }
        val ds = if (useT) tab.map { it.d } else plug.map { it.d }
        val n = ph.size
        val mean = if (n > 0) ph.sum() / n else null
        val kg = if (ks.isNotEmpty()) exp(ks.sumOf { ln(it) } / ks.size) else null
        val cr = w.curves.map { c ->
            var d0: Double? = null; var d1: Double? = null; var nv = 0; var mx = Double.NEGATIVE_INFINITY; var mn = Double.POSITIVE_INFINITY
            for (i in c.values.indices) { val v = c.values[i]; if (!v.isFinite()) continue; nv++; if (v > mx) mx = v; if (v < mn) mn = v; if (d0 == null) d0 = c.depths[i]; d1 = c.depths[i] }
            var top = 0; var gt = 0
            if (nv > 0) for (v in c.values) { if (!v.isFinite()) continue; if (abs(v - mx) <= abs(mx) * 0.001) top++; if (v > 3.2) gt++ }
            CurveSum(c.name, c.unit, nv, c.values.size, d0, d1, mx, mn, top, gt)
        }
        val fl = ArrayList<String>()
        if (w.x == null && w.lat == null) fl += "no coordinates"
        if (w.kb == null) fl += "no KB"
        if (w.tdmd == null) fl += "no TD MD"
        if (w.curves.isEmpty()) fl += "no log curves"
        if (n == 0) fl += "no plug porosity"
        for (c in cr) {
            if (RE_RHO.containsMatchIn(c.n) && c.gt > 0) fl += "${c.n}: ${c.gt} samples > 3.2 g/cc (max ${f(c.mx)})"
            if (RE_RES.containsMatchIn(c.n) && c.nv > 0 && c.mx >= 1000 && c.top.toDouble() / c.nv >= 0.01) fl += "${c.n}: plateau at ${f(c.mx)} (${(100.0 * c.top / c.nv).roundToInt()}% of samples)"
            if (c.len > 0 && c.nv.toDouble() / c.len < 0.5 && !RE_CORE.containsMatchIn(c.n)) fl += "${c.n}: only ${(100.0 * c.nv / c.len).roundToInt()}% valid"
            if (c.d0 != null && c.d1 != null && c.d1 < c.d0) fl += "${c.n}: depths not increasing"
        }
        if (ds.isNotEmpty() && cr.isNotEmpty()) {
            val l0 = cr.mapNotNull { it.d0 }.minOrNull() ?: Double.POSITIVE_INFINITY
            val l1 = cr.mapNotNull { it.d1 }.maxOrNull() ?: Double.NEGATIVE_INFINITY
            if (ds.min() < l0 - 0.5 || ds.max() > l1 + 0.5) fl += "plug depths outside the logged interval (${f(l0)}–${f(l1)} m)"
        }
        if (n in 1..9) fl += "only $n plug porosity values"
        val ex = Regex("fictitious|example", RegexOption.IGNORE_CASE).containsMatchIn(w.name)
        if (ex) fl.add(0, "built-in example / test well: excluded from the map")
        return WellSum(
            w.name, ex, w.x, w.y, w.lat, w.lon, w.kb, w.tdmd, cr, src, if (useT) tab.size else plug.size, n,
            ds.minOrNull(), ds.maxOrNull(), mean, if (n > 0) ph.min() else null, if (n > 0) ph.max() else null, kg, ks.size,
            nb, nf, fc, ft, lc, lt, fl,
        )
    }

    /** "Export this summary (CSV)" of Windows. */
    fun csv(m: List<WellSum>): String {
        val l = arrayListOf("Well,X_m,Y_m,Lat,Lon,KB_m,TD_MD_m,N_curves,N_plug_points,Plug_source,PHIE_mean_pct,PHIE_min_pct,PHIE_max_pct,K_geomean_mD,N_K,N_beds,N_beds_with_facies,Flags")
        fun s(v: Any?): String {
            val t = when (v) { null -> ""; is Double -> if (v == Math.rint(v) && abs(v) < 1e15) v.toLong().toString() else v.toString(); else -> v.toString() }
            return if (Regex("[\",\n]").containsMatchIn(t)) "\"" + t.replace("\"", "\"\"") + "\"" else t
        }
        for (w in m) l += listOf(w.name, w.x, w.y, w.lat, w.lon, w.kb, w.tdmd, w.curves.size, w.nplug, w.src, w.phi, w.phiMin, w.phiMax, w.k, w.nk, w.nb, w.nf, w.flags.joinToString(" | ")).joinToString(",") { s(it) }
        return l.joinToString("\n")
    }

    /** Categories (facies or lithology keys) over the wells used in the map, sorted. */
    fun catKeys(m: List<WellSum>, fac: Boolean): List<String> {
        val t = HashMap<String, Double>()
        for (w in m) { if (w.ex) continue; for ((k, v) in if (fac) w.fac else w.lith) t[k] = (t[k] ?: 0.0) + v }
        return t.keys.sorted()
    }

    const val READY_NOTE = "What this checks: presence of the data, depth coverage, and a few automatic warnings (density above 3.2 g/cc, resistivity plateaus, mostly-empty curves, plugs outside the logged interval). It does not judge whether values are right. “…with facies” counts beds that have a facies code, not where those codes come from: the project does not record whether a description is real or a test file, so check that yourself before using any facies."
    const val PROP_NOTE = "Plain statistics of the measured plug values loaded in the project (not interpolated, not weighted by thickness). Porosity is shown in % (values ≤ 1.5 are read as fractions and multiplied by 100). A mean over plugs depends on where the plugs were taken: it is not an average of the reservoir. K is a geometric mean of the values > 0."
}
