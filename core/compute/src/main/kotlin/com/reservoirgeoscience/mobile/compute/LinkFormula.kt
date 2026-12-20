package com.reservoirgeoscience.mobile.compute

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * FORMULA window of the Windows Linked view (foTok / foCompile / foRun):
 * new variables computed from the logs with IF / AND / OR, comparisons,
 * arithmetic, functions and statistics (VMIN, VMAX, VMEAN, VSTD, VPCT).
 * Empty values (NaN) propagate as in Windows: a comparison with a gap gives
 * a gap, never 0.
 */
object LinkFormula {

    /** One formula as saved by the user (single well: the "Wells" choice of Windows is not needed). */
    data class Def(
        val name: String = "F1",
        val unit: String = "",
        val expr: String = "",
        /** Traces chosen for V1…V16 (variable names, "" = none). */
        val vars: List<String> = List(16) { "" },
        /** "in" = from input traces, "user" = between [top] and [bottom]. */
        val mode: String = "in",
        val top: String = "",
        val bottom: String = "",
        /** Keep the predicted class where the formula gives no value. */
        val keep: Boolean = false,
    )

    data class Stats(val n: Int, val min: Double, val max: Double, val mean: Double, val flag: Boolean, val ones: Int, val kept: Int, val zero: Int)

    data class Result(val values: DoubleArray, val stats: Stats?, val error: String?, val used: List<String> = emptyList())

    /** Scope of the statistics functions and of the computation. */
    class Ctx(val n: Int, val ok: (Int) -> Boolean)

    private class Tok(val t: Char, val v: String, val num: Double = 0.0, val q: Boolean = false, val p: Int = 0)

    private val RE_N = Regex("^(\\d+\\.?\\d*([eE][+-]?\\d+)?|\\.\\d+([eE][+-]?\\d+)?)")
    private val RE_ID = Regex("^[A-Za-z_][A-Za-z0-9_.]*")
    private val RE_OP = Regex("^(<=|>=|<>|!=|==|&&|\\|\\||\\*\\*|[-+*/%^<>=!(),])")
    private val RE_CMP = Regex("^(<=|>=|<>|!=|==|=|<|>)$")

    private fun tok(s: String): List<Tok> {
        val t = ArrayList<Tok>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c.isWhitespace()) { i++; continue }
            if (c == '"' || c == '\'' || c == '[') {
                val cl = if (c == '[') ']' else c
                val j = s.indexOf(cl, i + 1)
                if (j < 0) throw IllegalArgumentException("Missing closing $cl at position ${i + 1}")
                t += Tok('i', s.substring(i + 1, j), q = true, p = i); i = j + 1; continue
            }
            val r = s.substring(i)
            val mn = RE_N.find(r)
            if (mn != null) { t += Tok('n', mn.value, num = mn.value.toDouble(), p = i); i += mn.value.length; continue }
            val mi = RE_ID.find(r)
            if (mi != null) { t += Tok('i', mi.value, p = i); i += mi.value.length; continue }
            val mo = RE_OP.find(r) ?: throw IllegalArgumentException("Unexpected character \"$c\" at position ${i + 1}")
            t += Tok('o', mo.value, p = i); i += mo.value.length
        }
        return t
    }

    private fun jsRound(x: Double) = if (x.isNaN()) x else floor(x + 0.5)
    private fun jsPow(a: Double, b: Double) = if (b.isNaN() || (abs(a) == 1.0 && b.isInfinite())) Double.NaN else a.pow(b)
    private fun jsSign(x: Double) = if (x.isNaN()) x else if (x > 0) 1.0 else if (x < 0) -1.0 else x

    private class Fn(val min: Int, val max: Int, val f: (DoubleArray) -> Double)

    private val FN: Map<String, Fn> = mapOf(
        "ABS" to Fn(1, 1) { abs(it[0]) }, "SQRT" to Fn(1, 1) { sqrt(it[0]) },
        "LOG" to Fn(1, 1) { kotlin.math.log10(it[0]) }, "LOG10" to Fn(1, 1) { kotlin.math.log10(it[0]) }, "LN" to Fn(1, 1) { kotlin.math.ln(it[0]) },
        "EXP" to Fn(1, 1) { kotlin.math.exp(it[0]) }, "SIN" to Fn(1, 1) { kotlin.math.sin(it[0]) }, "COS" to Fn(1, 1) { kotlin.math.cos(it[0]) },
        "TAN" to Fn(1, 1) { kotlin.math.tan(it[0]) }, "ASIN" to Fn(1, 1) { kotlin.math.asin(it[0]) }, "ACOS" to Fn(1, 1) { kotlin.math.acos(it[0]) },
        "ATAN" to Fn(1, 1) { kotlin.math.atan(it[0]) }, "FLOOR" to Fn(1, 1) { floor(it[0]) }, "CEIL" to Fn(1, 1) { ceil(it[0]) },
        "ROUND" to Fn(1, 1) { jsRound(it[0]) }, "SIGN" to Fn(1, 1) { jsSign(it[0]) }, "POW" to Fn(2, 2) { jsPow(it[0], it[1]) },
        "ATAN2" to Fn(2, 2) { kotlin.math.atan2(it[0], it[1]) },
        "MIN" to Fn(1, 99) { a -> var m = Double.POSITIVE_INFINITY; for (x in a) { if (x.isNaN()) return@Fn Double.NaN; if (x < m) m = x }; m },
        "MAX" to Fn(1, 99) { a -> var m = Double.NEGATIVE_INFINITY; for (x in a) { if (x.isNaN()) return@Fn Double.NaN; if (x > m) m = x }; m },
        "MEAN" to Fn(1, 99) { a -> var s = 0.0; for (x in a) { if (x.isNaN()) return@Fn Double.NaN; s += x }; s / a.size },
        "CLIP" to Fn(3, 3) { (x, a, b) -> if (x < a) a else if (x > b) b else x },
        "ISNAN" to Fn(1, 1) { if (it[0].isNaN()) 1.0 else 0.0 },
        "COALESCE" to Fn(2, 2) { if (it[0].isNaN()) it[1] else it[0] },
    )

    private operator fun DoubleArray.component1() = this[0]
    private operator fun DoubleArray.component2() = this[1]
    private operator fun DoubleArray.component3() = this[2]

    private val AGG = setOf("VMIN", "VMAX", "VMEAN", "VSTD", "VPCT")

    private fun agg(ctx: Ctx, up: String, ag: (Int) -> Double, pp: Double): Double {
        var mn = Double.POSITIVE_INFINITY; var mx = Double.NEGATIVE_INFINITY; var sm = 0.0; var sq = 0.0; var ct = 0
        val vals = if (up == "VPCT") ArrayList<Double>() else null
        for (i in 0 until ctx.n) {
            if (!ctx.ok(i)) continue
            val v = ag(i); if (!v.isFinite()) continue
            ct++; sm += v; sq += v * v; if (v < mn) mn = v; if (v > mx) mx = v; vals?.add(v)
        }
        if (ct == 0) return Double.NaN
        return when (up) {
            "VMIN" -> mn; "VMAX" -> mx; "VMEAN" -> sm / ct
            "VSTD" -> { val m = sm / ct; sqrt(max(0.0, sq / ct - m * m)) }
            else -> { val a = vals!!.sorted(); val p = pp / 100 * (a.size - 1); val lo = floor(p).toInt(); val hi = ceil(p).toInt(); a[lo] + (a[hi] - a[lo]) * (p - lo) }
        }
    }

    /** Compiles [src]; [resolve] gives the values of a name (null = unknown). */
    fun compile(src: String, resolve: (String) -> DoubleArray?, ctx: Ctx?): Pair<(Int) -> Double, List<String>> {
        val t = tok(src)
        if (t.isEmpty()) throw IllegalArgumentException("The formula is empty.")
        var k = 0
        val used = ArrayList<String>()
        fun isOp(v: String) = k < t.size && t[k].t == 'o' && t[k].v == v
        fun isKw(v: String) = k < t.size && t[k].t == 'i' && !t[k].q && t[k].v.uppercase() == v
        lateinit var pOr: () -> (Int) -> Double
        lateinit var pUn: () -> (Int) -> Double
        fun pPri(): (Int) -> Double {
            val tk = t.getOrNull(k) ?: throw IllegalArgumentException("The formula ends unexpectedly.")
            if (tk.t == 'n') { k++; val v = tk.num; return { v } }
            if (tk.t == 'o' && tk.v == "(") {
                k++; val e = pOr(); if (!isOp(")")) throw IllegalArgumentException("Missing \")\"."); k++; return e
            }
            if (tk.t == 'i') {
                k++
                val nm = tk.v; val up = nm.uppercase()
                if (!tk.q && isOp("(")) {
                    k++
                    val args = ArrayList<(Int) -> Double>()
                    if (!isOp(")")) { args += pOr(); while (isOp(",")) { k++; args += pOr() } }
                    if (!isOp(")")) throw IllegalArgumentException("Missing \")\" after the arguments of $up.")
                    k++
                    if (up in AGG) {
                        if (ctx == null) throw IllegalArgumentException("$up cannot be used here.")
                        val need = if (up == "VPCT") 2 else 1
                        if (args.size != need) throw IllegalArgumentException(up + (if (need == 2) "(trace, percent 0-100)" else "(trace)") + " needs $need argument(s).")
                        val ag = args[0]
                        val pp = if (need == 2) args[1](0) else 0.0
                        if (need == 2 && !(pp in 0.0..100.0)) throw IllegalArgumentException("VPCT: the percent must be a number between 0 and 100.")
                        var cache: Double? = null
                        return { _ -> cache ?: agg(ctx, up, ag, pp).also { cache = it } }
                    }
                    if (up == "IF") {
                        if (args.size != 3) throw IllegalArgumentException("IF needs 3 arguments: IF(condition, value if true, value if false).")
                        val (c, a, b) = Triple(args[0], args[1], args[2])
                        return { i -> val u = c(i); if (u.isNaN()) Double.NaN else if (u != 0.0) a(i) else b(i) }
                    }
                    val d = FN[up] ?: throw IllegalArgumentException("Unknown function $up.")
                    if (args.size < d.min || args.size > d.max) throw IllegalArgumentException("$up needs " + (if (d.min == d.max) "${d.min}" else "${d.min} to ${d.max}") + " argument(s).")
                    val f = d.f
                    return { i -> f(DoubleArray(args.size) { q -> args[q](i) }) }
                }
                if (!tk.q) when (up) {
                    "PI" -> return { Math.PI }
                    "NAN", "NULL" -> return { Double.NaN }
                    "TRUE" -> return { 1.0 }
                    "FALSE" -> return { 0.0 }
                }
                val arr = resolve(nm) ?: throw IllegalArgumentException("Unknown name \"$nm\" (use V1…V16, DEPTH or a curve name).")
                used += nm
                return { i -> arr[i] }
            }
            throw IllegalArgumentException("Unexpected \"${tk.v}\" at position ${tk.p + 1}")
        }
        fun pPow(): (Int) -> Double {
            val a = pPri()
            if (isOp("^") || isOp("**")) { k++; val b = pUn(); return { i -> jsPow(a(i), b(i)) } }
            return a
        }
        fun pUnary(): (Int) -> Double {
            if (isOp("-")) { k++; val a = pUn(); return { i -> -a(i) } }
            if (isOp("+")) { k++; return pUn() }
            return pPow()
        }
        pUn = ::pUnary
        fun pMul(): (Int) -> Double {
            var a = pUn()
            while (isOp("*") || isOp("/") || isOp("%")) {
                val o = t[k].v; k++; val b = pUn(); val x = a
                a = when (o) {
                    "*" -> { i -> x(i) * b(i) }
                    "/" -> { i -> val d = b(i); if (d == 0.0) Double.NaN else x(i) / d }
                    else -> { i -> val d = b(i); if (d == 0.0) Double.NaN else x(i) % d }
                }
            }
            return a
        }
        fun pAdd(): (Int) -> Double {
            var a = pMul()
            while (isOp("+") || isOp("-")) {
                val o = t[k].v; k++; val b = pMul(); val x = a
                a = if (o == "+") { i -> x(i) + b(i) } else { i -> x(i) - b(i) }
            }
            return a
        }
        fun pCmp(): (Int) -> Double {
            var a = pAdd()
            while (k < t.size && t[k].t == 'o' && RE_CMP.matches(t[k].v)) {
                val o = t[k].v; k++; val b = pAdd(); val x = a
                a = { i ->
                    val u = x(i); val v = b(i)
                    if (u.isNaN() || v.isNaN()) Double.NaN else {
                        val r = when (o) { "<" -> u < v; ">" -> u > v; "<=" -> u <= v; ">=" -> u >= v; "<>", "!=" -> u != v; else -> u == v }
                        if (r) 1.0 else 0.0
                    }
                }
            }
            return a
        }
        fun pNot(): (Int) -> Double {
            if (isKw("NOT") || isOp("!")) { k++; val a = pNot(); return { i -> val u = a(i); if (u.isNaN()) Double.NaN else if (u == 0.0) 1.0 else 0.0 } }
            return pCmp()
        }
        fun pAnd(): (Int) -> Double {
            var a = pNot()
            while (isKw("AND") || isOp("&&")) {
                k++; val b = pNot(); val x = a
                a = { i -> val u = x(i); if (u == 0.0) 0.0 else { val v = b(i); if (v == 0.0) 0.0 else if (u.isNaN() || v.isNaN()) Double.NaN else 1.0 } }
            }
            return a
        }
        pOr = {
            var a = pAnd()
            while (isKw("OR") || isOp("||")) {
                k++; val b = pAnd(); val x = a
                a = { i ->
                    val u = x(i)
                    if (u != 0.0 && !u.isNaN()) 1.0 else { val v = b(i); if (v != 0.0 && !v.isNaN()) 1.0 else if (u.isNaN() || v.isNaN()) Double.NaN else 0.0 }
                }
            }
            a
        }
        val fn = pOr()
        if (k < t.size) throw IllegalArgumentException("Unexpected \"${t[k].v}\" at position ${t[k].p + 1}.")
        return fn to used
    }

    private fun num(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

    /**
     * Runs [f] on the samples. [names]/[values] are the available variables
     * (the formula's own name is skipped), [classes] the predicted class
     * (1…K) used by CLASS / UC and by "keep".
     */
    fun run(f: Def, depth: DoubleArray, names: List<String>, values: List<DoubleArray>, classes: DoubleArray?): Result {
        val n = depth.size
        val arr = DoubleArray(n) { Double.NaN }
        val t0 = if (f.mode == "user") num(f.top) ?: Double.NEGATIVE_INFINITY else Double.NEGATIVE_INFINITY
        val t1 = if (f.mode == "user") num(f.bottom) ?: Double.POSITIVE_INFINITY else Double.POSITIVE_INFINITY
        val ctx = Ctx(n) { i -> depth[i] in t0..t1 }
        val resolve: (String) -> DoubleArray? = { nm ->
            val m = Regex("^V(\\d+)$", RegexOption.IGNORE_CASE).find(nm)
            if (m != null) {
                val q = m.groupValues[1].toInt()
                if (q < 1 || q > 16) null else {
                    val vn = f.vars.getOrNull(q - 1).orEmpty()
                    if (vn.isEmpty()) throw IllegalArgumentException("V$q is used but no trace is selected for it.")
                    val j = names.indexOf(vn)
                    if (j < 0) throw IllegalArgumentException("V$q = \"$vn\" is not available for this well.")
                    values[j]
                }
            } else if (nm.equals("DEPTH", true)) depth
            else if (nm.equals("CLASS", true) || nm.equals("UC", true)) classes ?: DoubleArray(n) { Double.NaN }
            else {
                val u = nm.uppercase()
                val j = names.indices.firstOrNull { z -> names[z] != f.name && (names[z].uppercase() == u || names[z].replace(Regex("^log10\\s+", RegexOption.IGNORE_CASE), "").uppercase() == u) }
                j?.let { values[it] }
            }
        }
        val (fn, used) = try { compile(f.expr, resolve, ctx) } catch (e: Exception) { return Result(arr, null, e.message ?: "Error") }
        var nv = 0; var mn = Double.POSITIVE_INFINITY; var mx = Double.NEGATIVE_INFINITY; var sm = 0.0; var ones = 0; var flag = true; var kept = 0; var zero = 0
        try {
            for (i in 0 until n) {
                var v = if (ctx.ok(i)) fn(i) else Double.NaN
                if (!v.isFinite() && f.keep && classes != null) { v = classes[i]; kept++ }
                if (v.isFinite()) {
                    arr[i] = v; nv++; if (v < mn) mn = v; if (v > mx) mx = v; sm += v
                    if (v == 1.0) ones++ else if (v != 0.0) flag = false
                    if (v == 0.0) zero++
                }
            }
        } catch (e: Exception) { return Result(arr, null, e.message ?: "Error") }
        return Result(arr, Stats(nv, mn, mx, if (nv > 0) sm / nv else Double.NaN, flag && nv > 0, ones, kept, zero), null, used)
    }

    /** Templates of the Windows FORMULA window: label, expression, V1–V3. */
    val TEMPLATES: List<Triple<String, String, List<String>>> = listOf(
        Triple("Clean · porous flag (0/1)", "IF(V1 < 0.35 AND V2 > 0.08, 1, 0)", listOf("VSH", "PHIE", "")),
        Triple("Net-pay flag: clean · porous · hydrocarbon", "IF(V1 < 0.35 AND V2 > 0.08 AND V3 < 0.5, 1, 0)", listOf("VSH", "PHIE", "SW")),
        Triple("Density porosity (matrix 2.65, fluid 1.0)", "CLIP((2.65 - V1) / (2.65 - 1.0), 0, 0.6)", listOf("RHOB", "", "")),
        Triple("Mean of two logs", "(V1 + V2) / 2", listOf("", "", "")),
        Triple("Neutron − density separation", "V1 - V2", listOf("", "", "")),
        Triple("Log10 of a log", "LOG(V1)", listOf("", "", "")),
        Triple("Linear rescale to 0–1 between two values", "CLIP((V1 - 20) / (150 - 20), 0, 1)", listOf("GR", "", "")),
        Triple("Keep values only inside a range, else empty", "IF(V1 > 60 AND V1 < 100, V1, NAN)", listOf("DT", "", "")),
        Triple("Normalise each log between its own well min and max", "(V1 - VMIN(V1)) / (VMAX(V1) - VMIN(V1))", listOf("GR", "", "")),
        Triple("Move part of UC1 into UC2 (cut-off on V1)", "IF(CLASS = 1 AND V1 < 0.35, 2, CLASS)", listOf("VSH", "", "")),
        Triple("Reclassify UC1 → UC3 on two conditions (other classes kept)", "IF(CLASS = 1 AND V1 < 0.35 AND V2 > 0.08, 3, CLASS)", listOf("VSH", "PHIE", "")),
        Triple("Reclassify with “keep the others” (return NAN elsewhere)", "IF(CLASS = 1 AND V1 < 0.35, 2, NAN)", listOf("VSH", "", "")),
    )

    const val HELP = "Operators: + − * / % ^ (power) · comparisons < <= > >= = <> · logic AND, OR, NOT (also && || !).\n" +
        "Conditions: IF(condition, value if true, value if false) — can be nested.\n" +
        "Functions: ABS, SQRT, LOG (log10), LN, EXP, POW(x,y), MIN, MAX, MEAN, CLIP(x,min,max), ROUND, FLOOR, CEIL, SIGN, SIN, COS, TAN, ISNAN(x), COALESCE(x, value if x is empty).\n" +
        "Statistics: VMIN(x), VMAX(x), VMEAN(x), VSTD(x), VPCT(x, p) — one value computed on the samples of the interval.\n" +
        "Predicted class: CLASS (or UC) = the class number of the sample, UC1 → 1, UC2 → 2 … Example: IF(CLASS = 1 AND V1 < 0.35, 2, CLASS) moves the UC1 samples with V1 below the cut-off into UC2; then choose Colours → “by formula” to see the new classes. The original classes are never modified. To keep all the other classes, either end the formula with CLASS (as above) or return NAN and tick “Keep the predicted class where the formula gives no value”. There is no class 0: the classes are 1…K.\n" +
        "Names: V1…V16 (the traces selected above), DEPTH, PI, NAN (empty value), TRUE, FALSE. A trace can also be typed by its name, or between quotes / brackets when it has spaces: \"log10 RES\".\n" +
        "Comparisons with an empty value (gap) give an empty result, so gaps are never counted as 0."
}

/** Quick-look petrophysics of the Linked view (display only, as lkPetro in Windows). */
object QuickPetro {
    data class Params(
        val gr: String = "", val rhob: String = "", val rt: String = "",
        val grmin: Double = 30.0, val grmax: Double = 130.0, val vm: String = "lin",
        val rma: Double = 2.65, val rfl: Double = 1.0, val phish: Double = 0.30,
        val a: Double = 1.0, val m: Double = 2.0, val n: Double = 2.0, val rw: Double = 0.05,
        val cv: Double = 0.35, val cp: Double = 0.08, val cs: Double = 0.5,
    )

    /** VSH, PHIE and SW on the samples (NaN where not available); null when the input curve is missing. */
    fun compute(p: Params, gr: Array<Double?>?, rhob: Array<Double?>?, rt: Array<Double?>?, n: Int): Triple<DoubleArray?, DoubleArray?, DoubleArray?> {
        val vsh = DoubleArray(n) { Double.NaN }; val phe = DoubleArray(n) { Double.NaN }; val sw = DoubleArray(n) { Double.NaN }
        for (i in 0 until n) {
            var vs = Double.NaN
            val gv = gr?.get(i); val rv = rhob?.get(i); val tv = rt?.get(i)
            if (gv != null && p.grmax > p.grmin) {
                val ig = ((gv - p.grmin) / (p.grmax - p.grmin)).coerceIn(0.0, 1.0)
                vs = when (p.vm) { "lar" -> 0.33 * (2.0.pow(2 * ig) - 1); "lat" -> 0.083 * (2.0.pow(3.7 * ig) - 1); else -> ig }
                vs = vs.coerceIn(0.0, 1.0); vsh[i] = vs
            }
            if (rv != null && p.rma > p.rfl) {
                var ph = ((p.rma - rv) / (p.rma - p.rfl)).coerceIn(0.0, 0.6)
                if (!vs.isNaN()) ph = max(0.0, ph - vs * p.phish)
                phe[i] = ph
                if (tv != null && tv > 0 && p.m > 0 && p.n > 0) {
                    val s = if (ph <= 0) 1.0 else (p.a * p.rw / (ph.pow(p.m) * tv)).pow(1 / p.n)
                    sw[i] = s.coerceIn(0.0, 1.0)
                }
            }
        }
        return Triple(gr?.let { vsh }, rhob?.let { phe }, rt?.let { sw })
    }
}

/** Stratigraphic filter of the Linked view (stWin in Windows). */
object StratFilter {
    data class Settings(
        /** all | unit | between | manual */
        val t: String = "all",
        val lv: String = "Formation",
        val top: String = "", val from: String = "", val to: String = "",
        val a: String = "", val b: String = "",
        val levels: Map<String, String> = emptyMap(),
    )

    data class Win(val a: Double, val b: Double, val err: String? = null)

    val RANK = mapOf("Formation" to 1.0, "Member" to 2.0, "Unit" to 3.0, "Unconformity" to 0.5, "Limit" to 0.5)
    val LEVELS = listOf("Formation" to "Formation", "Member" to "Member", "Unit" to "Unit", "Unconformity" to "Unconformity (not a unit)", "Limit" to "Other limit (not a unit)")

    fun level(s: Settings, name: String) = s.levels[name] ?: if (name.trim().equals("dh", true)) "Unconformity" else "Formation"

    fun label(s: Settings) = when (s.t) {
        "all" -> "whole interpreted section"
        "manual" -> "Top ${s.a} – Base ${s.b} m"
        "between" -> "${s.from} → ${s.to}"
        else -> "${s.lv} ${s.top}"
    }

    private fun num(s: String) = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

    /** Interval [a, b) kept by the filter, for tops sorted by depth. */
    fun window(tops: List<Pair<String, Double>>, s: Settings): Win {
        fun find(nm: String) = tops.firstOrNull { it.first.lowercase() == nm.trim().lowercase() }
        return when (s.t) {
            "all" -> Win(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY)
            "manual" -> {
                val a = num(s.a); val b = num(s.b)
                if (a == null || b == null || b <= a) Win(0.0, 0.0, "invalid manual Top/Base") else Win(a, b)
            }
            "between" -> {
                val t1 = find(s.from); val t2 = find(s.to)
                when {
                    t1 == null -> Win(0.0, 0.0, "top \"${s.from}\" not found")
                    t2 == null -> Win(0.0, 0.0, "top \"${s.to}\" not found")
                    t2.second <= t1.second -> Win(0.0, 0.0, "\"${s.to}\" is not below \"${s.from}\"")
                    else -> Win(t1.second, t2.second)
                }
            }
            else -> {
                val t = find(s.top) ?: return Win(0.0, 0.0, if (s.top.isNotEmpty()) "top \"${s.top}\" not found" else "no top chosen")
                val rk = RANK[s.lv] ?: 1.0
                val nx = tops.firstOrNull { it.second > t.second && (RANK[level(s, it.first)] ?: 1.0) <= rk }
                Win(t.second, nx?.second ?: Double.POSITIVE_INFINITY)
            }
        }
    }
}
