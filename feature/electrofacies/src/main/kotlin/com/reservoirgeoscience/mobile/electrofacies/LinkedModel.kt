package com.reservoirgeoscience.mobile.electrofacies

import android.content.Context
import com.reservoirgeoscience.mobile.compute.ElectrofaciesML
import com.reservoirgeoscience.mobile.compute.ElectrofaciesML.Classification
import com.reservoirgeoscience.mobile.compute.LinkFormula
import com.reservoirgeoscience.mobile.compute.QuickPetro
import com.reservoirgeoscience.mobile.compute.StratFilter
import com.reservoirgeoscience.mobile.model.Curve
import org.json.JSONArray
import kotlin.math.floor
import kotlin.math.min

/** Brush palette of the Linked view (LKP0 in Windows). */
val LKP0 = listOf("#e6194b", "#ffe119", "#3cb44b", "#4363d8", "#911eb4", "#f58231", "#46f0f0", "#808080")

/** Class palette (PAL in Windows). */
val PAL = ElectrofaciesML.PALETTE
val LCOL = listOf("#1a7a3a", "#2f6db5", "#c2417a", "#a05a00")
val XCOL = listOf("#d62728", "#1f5fa8")

/** One crossplot of the Linked view; axes are variable names ("" = default). */
data class Xp(
    val id: String = "A", val x: String = "", val y: String = "",
    val rx: Boolean = false, val ry: Boolean = false,
    val x0: Double? = null, val x1: Double? = null, val y0: Double? = null, val y1: Double? = null,
    val lib: String = "",
)

/** Per-curve log display ("Curve scales, reverse, log and colours"). */
data class CScale(
    val lo: Double? = null, val hi: Double? = null, val rev: Boolean = false, val log: Boolean = false, val col: String = "",
    /** "" none, L left border, R right border, V to a cut-off. */
    val fill: String = "", val fcol: String = "", val fcol2: String = "", val fval: Double? = null,
) {
    val empty get() = this == CScale()
}

/** Everything the user sets in the Linked view (saved with the project, as Windows keeps it in its storage). */
data class LinkSettings(
    val xp: List<Xp> = listOf(Xp("A"), Xp("B")),
    val hv: String = "",
    val bins: Int = 30,
    /** Curve 1 of tracks 1–4: "" = default (variable t), "-" = none. */
    val cv: List<String> = listOf("", "", "", ""),
    val cx: List<List<String>> = listOf(emptyList(), emptyList(), emptyList(), emptyList()),
    val fill: List<Boolean> = listOf(false, false, false, false),
    val fcol: List<List<String>> = List(4) { listOf("#ffd966", "#9ec5f4") },
    /** class | mine | none | f:NAME */
    val mode: String = "class",
    val cur: Int = 1,
    val palette: List<String> = LKP0,
    val classColors: List<String> = emptyList(),
    val classNames: Map<String, List<String>> = emptyMap(),
    val tk: Boolean = true, val lab: Boolean = true, val fo: Boolean = true, val grid: Boolean = true,
    val hide: List<Int> = emptyList(),
    val hideF: Map<String, List<String>> = emptyMap(),
    val extra: List<String> = emptyList(),
    val formulas: List<LinkFormula.Def> = emptyList(),
    val cs: Map<String, CScale> = emptyMap(),
    val units: Map<String, String> = emptyMap(),
    val petro: QuickPetro.Params = QuickPetro.Params(),
    val strat: StratFilter.Settings = StratFilter.Settings(),
    /** Add to the selection instead of replacing it (Shift in Windows). */
    val addMode: Boolean = false,
) {
    fun pc(q: Int): String {
        val i = Math.floorMod(q, PAL.size)
        val c = classColors.getOrNull(i)
        return if (c != null && Regex("^#[0-9a-fA-F]{6}$").matches(c)) c else PAL[i]
    }
    fun brush(i: Int) = palette.getOrNull(i - 1) ?: LKP0[(i - 1).coerceIn(0, 7)]
}

data class VarInfo(val canon: String = "", val unit: String = "", val std: Boolean = false, val cls: Boolean = false, val formula: Boolean = false)

/** Samples of the Linked view (the "D" object of Windows), for one well and one result. */
class LinkData(
    val r: Classification,
    val source: Source,
    val depth: DoubleArray,
    val lab: IntArray,
    val v: List<DoubleArray>,
    val vn: List<String>,
    val vk: List<VarInfo>,
    val iVsh: Int, val iPhie: Int, val iSw: Int, val iCls: Int,
    val pinfo: String,
    val pFound: Triple<Boolean, Boolean, Boolean>,
    val fst: Map<String, LinkFormula.Stats>,
    val ferr: Map<String, String>,
    val tops: List<Pair<String, Double>>,
    /** Extra logs that can still be added (name to unit). */
    val canAdd: List<String>,
    val extraSig: String,
) {
    val n get() = depth.size
    val k get() = r.classes.size
    val vis: IntArray = ElectrofaciesML.sampleIdx(depth.size, 8000, 7)
    private val rng = arrayOfNulls<Pair<Double, Double>>(v.size)
    private val sorted = arrayOfNulls<DoubleArray>(v.size)

    fun idx(name: String, def: Int): Int = vn.indexOf(name).takeIf { it >= 0 } ?: def.coerceIn(0, vn.size - 1)

    /** P0.5–P99.5 (0–1 for VSH and SW), as lkRange. */
    fun range(j: Int): Pair<Double, Double> {
        rng[j]?.let { return it }
        val s = sortedOf(j)
        if (s.isEmpty()) return (0.0 to 1.0).also { rng[j] = it }
        var lo = s[floor(s.size * 0.005).toInt()]; var hi = s[min(s.size - 1, floor(s.size * 0.995).toInt())]
        if (j == iVsh || j == iSw) { lo = 0.0; hi = 1.0 } else if (j == iPhie) { lo = 0.0; hi = maxOf(0.1, hi) }
        if (!(hi > lo)) { lo = s[0]; hi = s[s.size - 1] + 1e-9 }
        return (lo to hi).also { rng[j] = it }
    }

    fun sortedOf(j: Int): DoubleArray = sorted[j] ?: v[j].filter { it.isFinite() }.sorted().toDoubleArray().also { sorted[j] = it }

    /** Integer codes (≤ 40 values, span ≤ 60) among the visible samples, as lkCodes. */
    fun codes(j: Int, flt: BooleanArray): Pair<Int, Int>? {
        val a = v[j]; val seen = HashSet<Long>(); var lo = Long.MAX_VALUE; var hi = Long.MIN_VALUE
        for (i in a.indices) {
            if (!flt[i]) continue
            val x = a[i]; if (!x.isFinite()) continue
            val r = Math.round(x)
            if (kotlin.math.abs(x - r) > 1e-6) return null
            if (seen.add(r)) { if (seen.size > 40) return null; if (r < lo) lo = r; if (r > hi) hi = r }
        }
        if (seen.isEmpty() || hi - lo > 60) return null
        return lo.toInt() to hi.toInt()
    }

    /** Scale of a curve in the log (lkScale): P1–P99 of the well unless set by the user. */
    data class Scale(val lo: Double, val hi: Double, val rev: Boolean, val log: Boolean, val col: String, val alo: Double, val ahi: Double, val fill: String, val fcol: String, val fcol2: String, val fval: Double?)

    fun scale(j: Int, cs: Map<String, CScale>): Scale {
        val all = sortedOf(j); val ov = cs[vn[j]] ?: CScale()
        val alo = if (all.isNotEmpty()) ElectrofaciesML.quantile(all, 0.01) else 0.0
        var ahi = if (all.isNotEmpty()) ElectrofaciesML.quantile(all, 0.99) else 1.0
        if (!(ahi > alo)) ahi = alo + 1
        var lo = ov.lo ?: alo; var hi = ov.hi ?: ahi
        if (ov.log) {
            val pos = all.filter { it > 0 }
            if (!(lo > 0)) lo = if (pos.isNotEmpty()) pos[floor(pos.size * 0.01).toInt()] else 0.01
            if (!(hi > lo)) hi = if (pos.isNotEmpty()) pos[min(pos.size - 1, floor(pos.size * 0.99).toInt())] else lo * 10
            if (!(hi > lo)) hi = lo * 10
        }
        if (!(hi > lo)) { lo = alo; hi = ahi }
        return Scale(lo, hi, ov.rev, ov.log, ov.col, alo, ahi, ov.fill, ov.fcol, ov.fcol2, ov.fval)
    }

    fun className(s: LinkSettings, q: Int): String {
        val custom = s.classNames[source.name]?.getOrNull(q)?.trim().orEmpty()
        if (custom.isNotEmpty()) return custom
        val code = r.classes.getOrNull(q)?.code.orEmpty()
        val m = Regex("^UC\\d+\\s*(.*)$").find(code)
        return if (m != null) m.groupValues[1] else if (code == "UC${q + 1}") "" else code
    }

    fun classLabel(s: LinkSettings, q: Int) = "UC${q + 1}" + className(s, q).let { if (it.isNotEmpty()) " $it" else "" }
}

/** Builds the samples: dataset logs, quick-look VSH/PHIE/SW, CLASS, extra logs and formulas (lkLoad + lkPetro). */
suspend fun buildLinkData(
    r: Classification, source: Source, s: LinkSettings, curveNames: List<String>, tops: List<Pair<String, Double>>,
    curve: suspend (String) -> Curve?,
): LinkData {
    val ds = r.dataset; val n = ds.n; val p = ds.p
    val v = ArrayList<DoubleArray>(); val vn = ArrayList<String>(); val vk = ArrayList<VarInfo>()
    for (j in 0 until p) {
        v += DoubleArray(n) { ds.raw[it * p + j] }
        vn += (if (ds.log10[j]) "log10 " else "") + ds.keys[j]
        val cn = ElectrofaciesML.canonOf(ds.keys[j])
        vk += VarInfo(if (cn == ElectrofaciesML.Canon.OTHER) "" else cn.name, curve(ds.keys[j])?.unit.orEmpty(), std = true)
    }
    suspend fun res(c: Curve): Array<Double?> = ElectrofaciesML.resample(c.depths, Array(c.values.size) { ElectrofaciesML.sentinel(c.values[it]) }, ds.depth, 0.5)
    suspend fun get(canon: ElectrofaciesML.Canon, pref: String): Pair<String, Array<Double?>>? {
        var nm: String? = null
        if (pref.isNotBlank()) nm = curveNames.firstOrNull { it.equals(pref.trim(), true) }
        if (nm == null && canon == ElectrofaciesML.Canon.GR) nm = curveNames.firstOrNull { it.equals("GR", true) }
        if (nm == null) nm = curveNames.firstOrNull { ElectrofaciesML.canonOf(it) == canon }
        val c = nm?.let { curve(it) } ?: return null
        return nm to res(c)
    }
    val pp = s.petro
    val g = get(ElectrofaciesML.Canon.GR, pp.gr); val rb = get(ElectrofaciesML.Canon.RHOB, pp.rhob); val rt = get(ElectrofaciesML.Canon.RES, pp.rt)
    val (vsh, phe, sw) = QuickPetro.compute(pp, g?.second, rb?.second, rt?.second, n)
    var iVsh = -1; var iPhie = -1; var iSw = -1
    vsh?.let { iVsh = v.size; v += it; vn += "VSH"; vk += VarInfo() }
    phe?.let { iPhie = v.size; v += it; vn += "PHIE"; vk += VarInfo() }
    sw?.let { iSw = v.size; v += it; vn += "SW"; vk += VarInfo() }
    val iCls = v.size
    val cls = DoubleArray(n) { r.labels[it] + 1.0 }
    v += cls; vn += "CLASS"; vk += VarInfo(cls = true)
    for (nm in s.extra) {
        val cn = curveNames.firstOrNull { it.equals(nm, true) } ?: continue
        val c = curve(cn) ?: continue
        val rs = res(c)
        v += DoubleArray(n) { rs[it] ?: Double.NaN }; vn += nm
        val k = ElectrofaciesML.canonOf(cn)
        vk += VarInfo(if (k == ElectrofaciesML.Canon.OTHER) "" else k.name, c.unit)
    }
    val fst = HashMap<String, LinkFormula.Stats>(); val ferr = HashMap<String, String>()
    for (f in s.formulas) {
        if (f.name.isBlank()) continue
        val rr = LinkFormula.run(f, ds.depth, vn.toList(), v.toList(), cls)
        if (rr.error != null) { ferr[f.name] = rr.error!!; continue }
        v += rr.values; vn += f.name; vk += VarInfo(unit = f.unit, formula = true); fst[f.name] = rr.stats!!
    }
    val have = vn.map { it.uppercase() }.toSet()
    val canAdd = curveNames.filter { it.uppercase() !in have }
    val info = "GR=${g?.first ?: "—"} · RHOB=${rb?.first ?: "—"} · RT=${rt?.first ?: "—"}"
    return LinkData(
        r, source, ds.depth, r.labels, v, vn, vk, iVsh, iPhie, iSw, iCls, info, Triple(g != null, rb != null, rt != null),
        fst, ferr, tops, canAdd, signature(s),
    )
}

/** Settings that require rebuilding the samples when they change. */
fun signature(s: LinkSettings) = listOf(s.extra, s.formulas, s.petro.copy(cv = 0.0, cp = 0.0, cs = 0.0)).toString()

/** Visible samples after the stratigraphic filter and the hidden classes (lkFilt). */
class Filter(val fpre: BooleanArray, val flt: BooleanArray, val nVis: Int, val msg: String?)

fun filterOf(d: LinkData, s: LinkSettings): Filter {
    val w = StratFilter.window(d.tops, s.strat)
    val fm = s.mode.takeIf { it.startsWith("f:") }?.substring(2)
    val jf = fm?.let { d.vn.indexOf(it) } ?: -1
    val hf = if (jf >= 0) s.hideF[fm].orEmpty().toSet() else emptySet()
    val hc = s.hide.toSet()
    val hid = if (jf >= 0) hf.isNotEmpty() else hc.isNotEmpty()
    val fpre = BooleanArray(d.n); val flt = BooleanArray(d.n); var nv = 0
    for (i in 0 until d.n) {
        val z = d.depth[i]
        var f0 = w.err == null && z >= w.a && z < w.b
        fpre[i] = f0
        if (f0 && hid) {
            if (jf >= 0) { val x = d.v[jf][i]; val key = if (x.isFinite()) Math.round(x).toString() else "—"; if (key in hf) f0 = false }
            else if (d.lab[i] in hc) f0 = false
        }
        flt[i] = f0; if (f0) nv++
    }
    return Filter(fpre, flt, nv, w.err?.let { "${it} — no sample of this well is used." })
}

// ---------------------------------------------------------------- crossplot library (digitised chartbook plates)

class PCurve(val n: String, val c: String, val d: Boolean, val pts: List<DoubleArray>, val tk: List<DoubleArray>)
class PBox(val n: String, val x0: Double, val x1: Double, val y0: Double, val y1: Double, val g: Boolean)
class PPt(val n: String, val x: Double, val y: Double, val f: Boolean)
class Plate(val id: String, val title: String, val x: String, val y: String, val curves: List<PCurve>, val boxes: List<PBox>?, val pts: List<PPt>) {
    val short get() = title.substringBefore(" (")
}

object Chartbook {
    @Volatile private var plates: List<Plate>? = null

    fun load(ctx: Context): List<Plate> = plates ?: synchronized(this) {
        plates ?: parse(ctx.assets.open("chartbook.json").bufferedReader().use { it.readText() }).also { plates = it }
    }

    private fun parse(txt: String): List<Plate> {
        val a = JSONArray(txt)
        fun pts(arr: JSONArray?) = if (arr == null) emptyList() else (0 until arr.length()).map { i -> val q = arr.getJSONArray(i); DoubleArray(q.length()) { q.getDouble(it) } }
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val cv = o.optJSONArray("curves")
            val bx = o.optJSONArray("boxes")
            val pt = o.optJSONArray("pts")
            Plate(
                o.getString("id"), o.getString("title"), o.getString("x"), o.getString("y"),
                if (cv == null) emptyList() else (0 until cv.length()).map { j ->
                    val c = cv.getJSONObject(j)
                    PCurve(c.optString("n"), c.optString("c", "#333333"), c.optInt("d", 0) == 1 || c.optBoolean("d", false), pts(c.optJSONArray("pts")), pts(c.optJSONArray("tk")))
                },
                bx?.let { b -> (0 until b.length()).map { j -> val q = b.getJSONObject(j); PBox(q.optString("n"), q.getDouble("x0"), q.getDouble("x1"), q.getDouble("y0"), q.getDouble("y1"), q.optInt("g", 0) == 1 || q.optBoolean("g", false)) } },
                if (pt == null) emptyList() else (0 until pt.length()).map { j -> val q = pt.getJSONObject(j); PPt(q.optString("n"), q.getDouble("x"), q.getDouble("y"), q.optInt("f", 0) == 1 || q.optBoolean("f", false)) },
            )
        }
    }

    private fun re(s: String) = Regex(s, RegexOption.IGNORE_CASE)
    private val URHO2 = re("^\\s*(g\\s*/\\s*(cc|cm3|cm\\^3|cm³)|gm\\s*/\\s*cc|g\\.cm-3|g/cm3)\\s*$")
    private val UFR = re("^\\s*(v\\s*/\\s*v|frac(tion)?|dec(imal)?|m3\\s*/\\s*m3|cm3\\s*/\\s*cm3)\\s*$")
    private val UPC = re("^\\s*(%|pu|p\\.u\\.|percent|porosity\\s+units?)\\s*$")
    private val UDF = re("^\\s*(us|µs|μs|usec|microsec(ond)?s?)\\s*/\\s*(ft|feet|foot)\\s*$")
    private val UDM = re("^\\s*(us|µs|μs|usec|microsec(ond)?s?)\\s*/\\s*m(eter|etre)?s?\\s*$")
    private val UPE2 = re("^\\s*(b\\s*/\\s*e|barns?\\s*/\\s*e(lectron)?s?|b/e)\\s*$")

    /** Unit choices of the "X unit / Y unit" lists (value, label). */
    val UOPT = listOf("" to "auto", "v/v" to "v/v (fraction)", "%" to "% / p.u.", "g/cc" to "g/cm³", "µs/ft" to "µs/ft", "µs/m" to "µs/m", "b/e" to "b/e", "-" to "none")

    class Info(val n: String, val u: String, val c: String, val std: Boolean, val src: String, val ov: String)

    private fun guess(d: LinkData, j: Int, nm: String): String {
        if (re("^(neutron|nphi\\w*|cnl\\w*|tnph\\w*|npor\\w*|neu\\w*|cnc\\w*|aphi\\w*|hnphi\\w*)$").matches(nm)) return if (d.range(j).second > 1.5) "%" else "v/v"
        if (re("^(rhob|rhoz|rhob_?\\w*|den|dens\\w*|density|zden|rho\\w*)$").matches(nm)) return "g/cc"
        if (re("^(dt|dtc|dtco\\w*|dt_?\\w*|sonic|ac|dtp)$").matches(nm) && !re("^dts").containsMatchIn(nm)) return "µs/ft"
        if (re("^(pe|pef\\w*|pefz|pe_?\\w*)$").matches(nm)) return "b/e"
        return ""
    }

    fun info(d: LinkData, j: Int, units: Map<String, String>): Info {
        val k = d.vk.getOrNull(j) ?: VarInfo()
        val nm = d.vn[j].replace(Regex("^log10\\s+"), "")
        var u = k.unit; var src = ""
        val ov = units[nm]
        if (!ov.isNullOrEmpty()) { u = if (ov == "-") "" else ov; src = "set by you" }
        else if (u.isEmpty() && !k.std && j != d.iVsh && j != d.iPhie && j != d.iSw) { val g = guess(d, j, nm); if (g.isNotEmpty()) { u = g; src = "inferred from the name" } }
        return Info(nm, u, k.canon, k.std, src, ov.orEmpty())
    }

    private fun role(d: LinkData, j: Int, kind: String, units: Map<String, String>): Double? {
        val q = info(d, j, units); val u = q.u; val n = q.n
        return when (kind) {
            "RHOB" -> if (URHO2.matches(u) || (q.std && q.c == "RHOB" && u.isEmpty())) 1.0 else null
            "NPHI" -> if (UFR.matches(u)) 0.01 else if (UPC.matches(u)) 1.0 else if (q.std && q.c == "NPHI" && u.isEmpty()) 0.01 else null
            "DT_FT" -> if (UDF.matches(u) || (q.std && q.c == "DT" && u.isEmpty())) 1.0 else null
            "DT_M" -> if (UDM.matches(u)) 1.0 else null
            "PE" -> if (UPE2.matches(u) || re("^(pe|pef|pefz|pe_?\\w*)$").matches(n) || (q.std && q.c == "PEF" && u.isEmpty())) 1.0 else null
            "M" -> if (re("^m(_slb|_chartbook)?$").matches(n)) 1.0 else null
            "N" -> if (re("^n(_slb|_chartbook)?$").matches(n)) 1.0 else null
            "K" -> if (re("^(k|pota|potk|potassium|k_?\\w*)$").matches(n) && (UPC.matches(u) || re("^\\s*(%|pct|percent|)\\s*$").matches(u))) 1.0 else null
            "THK" -> if (re("^(thk|th_?k(_?ratio|_?slb)?|th/k)$").matches(n)) 1.0 else null
            else -> null
        }
    }

    class Orient(val direct: Boolean, val sx: Double, val sy: Double)

    fun orient(d: LinkData, jx: Int, jy: Int, ch: Plate, units: Map<String, String>): Orient? {
        var a = role(d, jx, ch.x, units); var b = role(d, jy, ch.y, units)
        if (a != null && b != null) return Orient(true, a, b)
        a = role(d, jx, ch.y, units); b = role(d, jy, ch.x, units)
        if (a != null && b != null) return Orient(false, a, b)
        return null
    }

    fun plates(all: List<Plate>, d: LinkData, jx: Int, jy: Int, units: Map<String, String>): List<Plate> =
        if (jx == jy) emptyList() else all.filter { orient(d, jx, jy, it, units) != null }

    /** Maps chart coordinates to data coordinates. */
    fun mapper(o: Orient): (Double, Double) -> Pair<Double, Double> = { cx, cy -> if (o.direct) cx * o.sx to cy * o.sy else cy * o.sx to cx * o.sy }

    /** "Fit axes to the chart": limits of the plate curves + 4 %. */
    fun fit(ch: Plate, o: Orient, fo: Boolean): DoubleArray? {
        val m = mapper(o)
        var x0 = Double.POSITIVE_INFINITY; var x1 = Double.NEGATIVE_INFINITY; var y0 = Double.POSITIVE_INFINITY; var y1 = Double.NEGATIVE_INFINITY
        for (cv in ch.curves) {
            if (cv.d && !fo) continue
            for (q in cv.pts) { val (a, b) = m(q[0], q[1]); if (a < x0) x0 = a; if (a > x1) x1 = a; if (b < y0) y0 = b; if (b > y1) y1 = b }
        }
        if (!(x1 > x0 && y1 > y0)) return null
        val dx = (x1 - x0) * 0.04; val dy = (y1 - y0) * 0.04
        fun r(v: Double) = Math.round(v * 1000) / 1000.0
        return doubleArrayOf(r(x0 - dx), r(x1 + dx), r(y0 - dy), r(y1 + dy))
    }
}
