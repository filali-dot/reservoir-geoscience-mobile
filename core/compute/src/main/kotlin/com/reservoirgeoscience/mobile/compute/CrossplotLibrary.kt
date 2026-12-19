package com.reservoirgeoscience.mobile.compute

import kotlin.math.sqrt

/**
 * Crossplot library: the calculated overlays of the Windows software
 * ("PETROPHYSICAL CROSSPLOT LIBRARY", E-01, D-01 and ND-01).
 *
 * As in Windows, the application supplies no matrix, fluid or pole value:
 * every line is drawn from parameters typed by the user, and every model is
 * flagged "calculated, unvalidated". Units are never converted: DT in µs/ft,
 * RHOB in g/cm³, Pe in b/e, NPHI in the unit chosen by the user, phi in v/v.
 */
object CrossplotLibrary {
    const val PHI_MAX_RHG = 0.37
    const val DOMAIN_EPS = 1e-12
    /** Lines run from phi = 0 to 0.40 in 0.01 steps, labelled every 0.10. */
    const val PHI_LIMIT = 0.40

    // ---- E-01 Density–Sonic ----

    /** E-01A Wyllie time average: phi = (DT − DTma)/(DTf − DTma). Not clamped. */
    fun wyllieSonicPhi(dt: Double, dtma: Double, dtf: Double): Double {
        checkMatrixFluid(dtma, dtf); require(dt > 0) { "DT must be > 0" }
        return finite((dt - dtma) / (dtf - dtma))
    }

    /** E-01A inverse: DT = DTma + phi·(DTf − DTma). */
    fun wyllieDt(phi: Double, dtma: Double, dtf: Double): Double = dtma + phi * (dtf - dtma)

    /** E-01B Raymer–Hunt–Gardner 1980, consolidated branch: 1/DT = (1−phi)²/DTma + phi/DTf. */
    fun rhgDt(phi: Double, dtma: Double, dtf: Double): Double {
        checkMatrixFluid(dtma, dtf)
        require(phi >= 0 && phi < 1) { "phi must be in [0,1)" }
        return finite(1 / ((1 - phi) * (1 - phi) / dtma + phi / dtf))
    }

    /** E-01B inverse (low-porosity root): a = DTma/(2 DTf) − 1 ; phi = −a − √(a² + DTma/DT − 1). */
    fun rhgSonicPhi(dt: Double, dtma: Double, dtf: Double): Double {
        checkMatrixFluid(dtma, dtf); require(dt > 0) { "DT must be > 0" }
        val a = dtma / (2 * dtf) - 1
        val d = finite(a * a + dtma / dt - 1)
        require(d >= 0) { "no real root" }
        return finite(-a - sqrt(d))
    }

    /** Volumetric density mixing: RHOB = (1−phi)·RHOma + phi·RHOf. */
    fun bulkDensity(phi: Double, rhoMa: Double, rhoF: Double): Double = (1 - phi) * rhoMa + phi * rhoF

    // ---- D-01 PEF–Density ----

    /** D-01: RHOB and Pe of a matrix/fluid mix, with U = Pe·RHOB mixed by volume. Returns (RHOB, Pe). */
    fun pefLine(phi: Double, rhoMa: Double, peMa: Double, rhoF: Double, peF: Double): Pair<Double, Double> {
        require(phi in 0.0..1.0) { "phi must be in [0,1]" }
        require(rhoMa > 0 && peMa > 0 && rhoF > 0 && peF > 0) { "poles must be > 0" }
        val rhob = bulkDensity(phi, rhoMa, rhoF)
        val u = (1 - phi) * peMa * rhoMa + phi * peF * rhoF
        return rhob to finite(u / rhob)
    }

    // ---- ND-01 Neutron–Density ----

    /** ND-01: linear mixing of RHOB and NPHI between a matrix and a fluid pole. Returns (RHOB, NPHI). */
    fun ndLine(phi: Double, rhoMa: Double, nMa: Double, rhoF: Double, nF: Double): Pair<Double, Double> {
        require(phi in 0.0..1.0) { "phi must be in [0,1]" }
        require(rhoMa > 0 && rhoF > 0) { "RHOma and RHOf must be > 0" }
        return bulkDensity(phi, rhoMa, rhoF) to finite((1 - phi) * nMa + phi * nF)
    }

    private fun checkMatrixFluid(dtma: Double, dtf: Double) {
        require(dtma > 0 && dtf > 0) { "DTma and DTf must be > 0" }
        require(dtf > dtma) { "DTf must be > DTma" }
    }

    private fun finite(x: Double): Double { require(x.isFinite()) { "computed result is not finite" }; return x }

    // ---- overlays ----

    /** Quantity carried by a crossplot axis, recognised from the curve name. */
    enum class Quantity { DT, RHOB, PE, NPHI, OTHER }

    val DT_NAMES = listOf("DT", "DTC", "DTCO", "AC", "DT24", "DTLN")
    val PE_NAMES = listOf("PEF", "PE", "PEFZ", "PEF8", "PDPE")

    fun quantity(curveName: String): Quantity {
        val n = curveName.uppercase()
        return when (n) {
            in DT_NAMES -> Quantity.DT
            in CurveAliases.RHOB + CurveAliases.RHOB_EXTRA -> Quantity.RHOB
            in PE_NAMES -> Quantity.PE
            in CurveAliases.NPHI + CurveAliases.NPHI_EXTRA -> Quantity.NPHI
            else -> Quantity.OTHER
        }
    }

    private val UDT = Regex("""^\s*(us|µs|μs|usec|microsec(ond)?s?)\s*/\s*(ft|feet|foot)\s*$""", RegexOption.IGNORE_CASE)
    private val URHO = Regex("""^\s*(g\s*/\s*(cc|cm3|cm\^3|cm³)|gm\s*/\s*cc|g\.cm-3|g/cm3)\s*$""", RegexOption.IGNORE_CASE)
    private val UPE = Regex("""^\s*(b\s*/\s*e|barns?\s*/\s*e(lectrons?)?|barn\s*/\s*electron)?\s*$""", RegexOption.IGNORE_CASE)
    private val UFRAC = Regex("""^\s*(v\s*/\s*v|frac(tion)?|dec(imal)?|m3\s*/\s*m3|cm3\s*/\s*cm3)\s*$""", RegexOption.IGNORE_CASE)
    private val UPCT = Regex("""^\s*(%|pu|p\.u\.|percent|porosity\s+units?)\s*$""", RegexOption.IGNORE_CASE)

    /**
     * Unit check. Windows refuses any other unit (no conversion). The mobile app
     * also accepts an empty unit, since many imported curves carry none.
     */
    fun unitOk(q: Quantity, unit: String, nphiPercent: Boolean = false): Boolean {
        if (unit.isBlank()) return true
        return when (q) {
            Quantity.DT -> UDT.matches(unit)
            Quantity.RHOB -> URHO.matches(unit)
            Quantity.PE -> UPE.matches(unit)
            Quantity.NPHI -> if (nphiPercent) UPCT.matches(unit) else UFRAC.matches(unit)
            Quantity.OTHER -> false
        }
    }

    /** One point of an overlay line, in data units, with its porosity. */
    data class LinePoint(val x: Double, val y: Double, val phi: Double)

    data class OverlayLine(
        val label: String,
        val color: String,
        val dash: Boolean,
        val points: List<LinePoint>,
    )

    data class Overlay(val lines: List<OverlayLine>, val notes: List<String>)

    /** User entries, kept as typed text (empty = not entered). */
    data class Pole(val label: String = "", val rho: String = "", val value: String = "")

    data class Settings(
        val e01On: Boolean = false,
        val dtma: String = "",
        val dtf: String = "",
        val rhoma: String = "",
        val rhof: String = "",
        val wyllie: Boolean = true,
        val rhg: Boolean = false,
        val d01On: Boolean = false,
        val d01RhoF: String = "",
        val d01PeF: String = "",
        val d01Rows: List<Pole> = List(3) { Pole() },
        val ndOn: Boolean = false,
        val ndPercent: Boolean = false,
        val ndRhoF: String = "",
        val ndNF: String = "",
        val ndRows: List<Pole> = List(3) { Pole() },
    )

    fun num(t: String): Double = t.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() } ?: Double.NaN

    /** Parameter check of each overlay; null when the entries are valid. */
    fun e01Error(s: Settings): String? {
        val dtma = num(s.dtma); val dtf = num(s.dtf); val rma = num(s.rhoma); val rf = num(s.rhof)
        if (!(dtma > 0 && dtf > 0 && rma > 0 && rf > 0)) return "Enter four positive numbers: DTma, DTf (µs/ft), RHOma, RHOf (g/cm³)."
        if (!(dtf > dtma)) return "DTf must be greater than DTma."
        if (!s.wyllie && !s.rhg) return "Select at least one model."
        return null
    }

    fun d01Error(s: Settings): String? {
        if (!(num(s.d01RhoF) > 0 && num(s.d01PeF) > 0)) return "Enter the fluid RHOf (g/cm³) and Pef, both positive."
        var any = false
        s.d01Rows.forEachIndexed { i, r ->
            if (r.rho.isBlank() && r.value.isBlank()) return@forEachIndexed
            if (!(num(r.rho) > 0 && num(r.value) > 0)) return "Matrix line ${i + 1}: enter RHOma (g/cm³) and Pema, both positive numbers."
            any = true
        }
        return if (any) null else "Enter at least one matrix line (RHOma and Pema)."
    }

    fun ndError(s: Settings): String? {
        if (!(num(s.ndRhoF) > 0) || !num(s.ndNF).isFinite()) return "Enter the fluid RHOf (g/cm³, positive) and the fluid NPHI in the unit chosen."
        var any = false
        s.ndRows.forEachIndexed { i, r ->
            if (r.rho.isBlank() && r.value.isBlank()) return@forEachIndexed
            if (!(num(r.rho) > 0) || !num(r.value).isFinite()) return "Matrix line ${i + 1}: enter RHOma (g/cm³, positive) and NPHIma (a number, negative allowed)."
            any = true
        }
        return if (any) null else "Enter at least one matrix line (RHOma and NPHIma)."
    }

    private val D01_COLORS = listOf("#b5651d", "#2a7f62", "#a02c5a")
    private val ND_COLORS = listOf("#c0392b", "#16807a", "#6c5ce7")

    /**
     * Lines to draw on a crossplot whose axes are the curves [xName]/[yName]
     * with units [xUnit]/[yUnit]. An overlay that does not fit the axes is not
     * drawn and gives a note instead, as in Windows.
     */
    fun overlay(s: Settings, xName: String, xUnit: String, yName: String, yUnit: String): Overlay {
        val qx = quantity(xName); val qy = quantity(yName)
        val lines = mutableListOf<OverlayLine>()
        val notes = mutableListOf<String>()
        fun axes(a: Quantity, b: Quantity) = (qx == a && qy == b) || (qx == b && qy == a)
        fun put(p: Pair<Double, Double>, aIsX: Boolean) = if (aIsX) p else p.second to p.first
        val phis = (0..(PHI_LIMIT * 100).toInt()).map { it / 100.0 }

        if (s.e01On) {
            val err = e01Error(s)
            when {
                !axes(Quantity.DT, Quantity.RHOB) -> notes += "E-01 not drawn: choose DT and RHOB as axes."
                !(unitOk(qx, xUnit) && unitOk(qy, yUnit)) -> notes += "E-01 not drawn: units must be µs/ft (DT) and g/cm³ (RHOB); found \"$xUnit\" and \"$yUnit\". No conversion is applied."
                err != null -> notes += "E-01 not drawn: $err"
                else -> {
                    val dtma = num(s.dtma); val dtf = num(s.dtf); val rma = num(s.rhoma); val rf = num(s.rhof)
                    val dtIsX = qx == Quantity.DT
                    if (s.wyllie) lines += OverlayLine(
                        "E-01A Wyllie — calculated, unvalidated", "#1c6bb0", false,
                        phis.map { phi -> put(wyllieDt(phi, dtma, dtf) to bulkDensity(phi, rma, rf), dtIsX).let { LinePoint(it.first, it.second, phi) } },
                    )
                    if (s.rhg) lines += OverlayLine(
                        "E-01B Raymer–Hunt–Gardner (φ ≤ 0.37) — calculated, unvalidated", "#7a3b99", true,
                        phis.filter { it <= PHI_MAX_RHG + DOMAIN_EPS }
                            .map { phi -> put(rhgDt(phi, dtma, dtf) to bulkDensity(phi, rma, rf), dtIsX).let { LinePoint(it.first, it.second, phi) } },
                    )
                }
            }
        }
        if (s.d01On) {
            val err = d01Error(s)
            when {
                !axes(Quantity.PE, Quantity.RHOB) -> notes += "D-01 not drawn: choose PEF and RHOB as axes."
                !(unitOk(qx, xUnit) && unitOk(qy, yUnit)) -> notes += "D-01 not drawn: units must be b/e (Pe) and g/cm³ (RHOB); found \"$xUnit\" and \"$yUnit\". No conversion is applied."
                err != null -> notes += "D-01 not drawn: $err"
                else -> {
                    val rf = num(s.d01RhoF); val pf = num(s.d01PeF); val peIsX = qx == Quantity.PE
                    s.d01Rows.forEachIndexed { i, r ->
                        if (r.rho.isBlank() && r.value.isBlank()) return@forEachIndexed
                        val label = r.label.trim().ifEmpty { "Matrix ${i + 1}" }.take(24)
                        lines += OverlayLine(
                            "D-01 $label — calculated, unvalidated", D01_COLORS[i % 3], false,
                            phis.map { phi -> pefLine(phi, num(r.rho), num(r.value), rf, pf).let { (rho, pe) -> put(pe to rho, peIsX) }.let { LinePoint(it.first, it.second, phi) } },
                        )
                    }
                }
            }
        }
        if (s.ndOn) {
            val err = ndError(s)
            when {
                !axes(Quantity.NPHI, Quantity.RHOB) -> notes += "ND-01 not drawn: choose NPHI and RHOB as axes."
                !(unitOk(qx, xUnit, s.ndPercent) && unitOk(qy, yUnit, s.ndPercent)) -> notes += "ND-01 not drawn: units must be NPHI (${if (s.ndPercent) "% / p.u." else "v/v"}) and RHOB (g/cm³); found \"$xUnit\" and \"$yUnit\". No conversion is applied."
                err != null -> notes += "ND-01 not drawn: $err"
                else -> {
                    val rf = num(s.ndRhoF); val nf = num(s.ndNF); val nIsX = qx == Quantity.NPHI
                    s.ndRows.forEachIndexed { i, r ->
                        if (r.rho.isBlank() && r.value.isBlank()) return@forEachIndexed
                        val label = r.label.trim().ifEmpty { "Matrix ${i + 1}" }.take(24)
                        lines += OverlayLine(
                            "ND-01 $label — linear approximation, unvalidated", ND_COLORS[i % 3], true,
                            phis.map { phi -> ndLine(phi, num(r.rho), num(r.value), rf, nf).let { (rho, n) -> put(n to rho, nIsX) }.let { LinePoint(it.first, it.second, phi) } },
                        )
                    }
                }
            }
        }
        return Overlay(lines, notes)
    }
}
