package com.reservoirgeoscience.mobile.compute

import com.reservoirgeoscience.mobile.model.Curve
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/*
 * Petrophysics, ported line by line from the Reservoir Geoscience Windows
 * software (index.html: geoVsh, geoSw, geoK, geoCalc and GEODEF) so that the
 * phone and the PC give the same numbers for the same parameters.
 */

enum class VshMethod(val code: String) { LINEAR("lin"), LARIONOV_TERTIARY("lt"), LARIONOV_OLDER("lo"), CLAVIER("cl"), STEIBER("st") }
enum class VshSource(val code: String) { GR("gr"), NEUTRON_DENSITY("nd"), MINIMUM("min") }
enum class PorosityMethod(val code: String) { ND_AVERAGE("nd"), ND_RMS("rms"), DENSITY("den"), NEUTRON("neu") }
enum class SwModel(val code: String) { ARCHIE("ar"), SIMANDOUX("sim"), INDONESIA("ind") }
enum class SwPorosity(val code: String) { PHIE("phie"), PHIT("phit") }
enum class PermeabilityModel(val code: String) { TIMUR("tim"), COATES("coates"), WYLLIE_ROSE("wr") }

/** Parameters with the same defaults as GEODEF in the Windows software. */
data class PetroParameters(
    val vshMethod: VshMethod = VshMethod.LINEAR,
    val vshSource: VshSource = VshSource.GR,
    val grClean: Double = 30.0,
    val grShale: Double = 130.0,
    val matrixDensity: Double = 2.65,
    val fluidDensity: Double = 1.0,
    val porosityMethod: PorosityMethod = PorosityMethod.ND_AVERAGE,
    val shalePorosity: Double = 0.30,
    val neutronShale: Double = 0.40,
    val densityShale: Double = 2.45,
    val a: Double = 1.0,
    val m: Double = 2.0,
    val n: Double = 2.0,
    val rw: Double = 0.05,
    val rsh: Double = 2.0,
    val swModel: SwModel = SwModel.ARCHIE,
    val swPorosity: SwPorosity = SwPorosity.PHIE,
    val permeabilityModel: PermeabilityModel = PermeabilityModel.TIMUR,
    val swi: Double = 0.2,
    val cutoffVsh: Double = 0.4,
    val cutoffPorosity: Double = 0.08,
    val cutoffSw: Double = 0.6,
    val ef1MaxVsh: Double = 0.25,
    val ef2MaxVsh: Double = 0.5,
    val ef3MaxVsh: Double = 0.75,
)

/** Curve-name aliases used by the Windows software to pick inputs automatically (GEOAL). */
object CurveAliases {
    val GR = listOf("GR", "SGR", "CGR", "GAMMA")
    val RHOB = listOf("RHOB", "RHOZ", "DEN", "DENS", "ZDEN")
    val NPHI = listOf("NPHI", "TNPH", "NPOR", "CNL", "NEU")
    val RT = listOf("RT90", "RLA5", "RD", "ILD", "LLD", "RT", "RDEP", "RT60", "AT90")

    fun pick(curves: List<Curve>, aliases: List<String>): Curve? =
        aliases.firstNotNullOfOrNull { a -> curves.firstOrNull { it.name.uppercase() == a } }

    /**
     * Mobile only: names tried after the Windows aliases when choosing the input
     * curves automatically (e.g. NEUTRON, RESD in the field exports). This only
     * picks inputs; it does not change any result.
     */
    val GR_EXTRA = listOf("GR_EDTC", "HCGR")
    val RHOB_EXTRA = listOf("DENSITY", "RHO")
    val NPHI_EXTRA = listOf("NEUTRON", "NPHI_LS", "PHIN")
    val RT_EXTRA = listOf("RESD", "RDEEP", "LLD3", "RES_DEEP", "RESM")

    fun names(names: List<String>, aliases: List<String>): String? =
        aliases.firstNotNullOfOrNull { a -> names.firstOrNull { it.uppercase() == a } }
}

/** Electrofacies classes of the Windows software (GEOEF). Code 0 = not classified. */
enum class Electrofacies(val code: Int, val label: String, val title: String, val color: String) {
    EF1(1, "EF1", "Clean reservoir", "#e89b0c"),
    EF2(2, "EF2", "Shaly reservoir", "#3a86e0"),
    EF3(3, "EF3", "Heterolithic", "#e0506a"),
    EF4(4, "EF4", "Shale", "#2e9e4f"),
}

class PetroResult(
    val depths: DoubleArray,
    val vsh: DoubleArray,
    val phit: DoubleArray,
    val phie: DoubleArray,
    val sw: DoubleArray,
    val permeability: DoubleArray,
    val net: BooleanArray,
    val pay: BooleanArray,
    /** 0 = unclassified, 1..4 = EF1..EF4. */
    val electrofacies: IntArray,
)

object Petrophysics {

    /** Vsh from the gamma-ray index (geoVsh). */
    fun vshFromIndex(index: Double, method: VshMethod): Double {
        val ig = index.coerceIn(0.0, 1.0)
        val v = when (method) {
            VshMethod.LARIONOV_TERTIARY -> 0.083 * (2.0.pow(3.7 * ig) - 1)
            VshMethod.LARIONOV_OLDER -> 0.33 * (2.0.pow(2 * ig) - 1)
            VshMethod.CLAVIER -> 1.7 - sqrt(3.38 - (ig + 0.7).pow(2))
            VshMethod.STEIBER -> ig / (3 - 2 * ig)
            VshMethod.LINEAR -> ig
        }
        return v.coerceIn(0.0, 1.0)
    }

    fun gammaRayIndex(gr: Double, grClean: Double, grShale: Double): Double {
        val span = (grShale - grClean).let { if (it == 0.0) 1.0 else it }
        return (gr - grClean) / span
    }

    /** Water saturation (geoSw); not clamped, as in the Windows code. */
    fun waterSaturation(p: PetroParameters, phi: Double, vsh: Double, rt: Double): Double {
        val v = if (vsh.isFinite()) vsh.coerceIn(0.0, 1.0) else 0.0
        if (p.swModel == SwModel.SIMANDOUX && p.rsh > 0) {
            val c = v / p.rsh
            val pm = phi.pow(p.m)
            return (p.a * p.rw / (2 * pm)) * (sqrt(c * c + 4 * pm / (p.a * p.rw * rt)) - c)
        }
        if (p.swModel == SwModel.INDONESIA && p.rsh > 0) {
            val den = v.pow(1 - v / 2) / sqrt(p.rsh) + phi.pow(p.m / 2) / sqrt(p.a * p.rw)
            return ((1 / sqrt(rt)) / den).pow(2 / p.n)
        }
        return ((p.a * p.rw) / (phi.pow(p.m) * rt)).pow(1 / p.n)
    }

    /** Permeability in mD from effective porosity (geoK, without the plug regression). */
    fun permeability(p: PetroParameters, phie: Double): Double {
        if (!(phie.isFinite() && phie > 0.001)) return Double.NaN
        val swi = max(0.01, if (p.swi == 0.0 || p.swi.isNaN()) 0.2 else p.swi)
        val k = when (p.permeabilityModel) {
            PermeabilityModel.COATES -> (100 * phie * phie * (1 - swi) / swi).pow(2)
            PermeabilityModel.WYLLIE_ROSE -> (250 * phie.pow(3) / swi).pow(2)
            PermeabilityModel.TIMUR -> (100 * phie.pow(2.25) / swi).pow(2)
        }
        return if (k.isFinite()) k.coerceIn(0.001, 100000.0) else Double.NaN
    }

    /**
     * Full interpretation on the depths of the first available curve among
     * RHOB, GR, NPHI, RT (as geoCalc). Other curves are read at the nearest
     * sample within 0.5 m. NPHI in percent (max > 1.5) is converted to v/v.
     */
    fun compute(
        p: PetroParameters,
        gr: Curve?,
        rhob: Curve?,
        nphi: Curve?,
        rt: Curve?,
        fromDepth: Double? = null,
        toDepth: Double? = null,
    ): PetroResult {
        val base = rhob ?: gr ?: nphi ?: rt ?: return empty()
        val idx = base.depths.indices.filter { i ->
            val d = base.depths[i]
            (fromDepth == null || d >= fromDepth) && (toDepth == null || d <= toDepth)
        }
        val neutronScale = if (nphi != null) {
            var mx = 0.0
            for (x in nphi.values) if (x.isFinite() && abs(x) > mx) mx = abs(x)
            if (mx > 1.5) 0.01 else 1.0
        } else 1.0
        fun at(c: Curve?, i: Int): Double = when {
            c == null -> Double.NaN
            c === base -> c.values[i]
            else -> c.valueNear(base.depths[i])
        }.let { if (it.isFinite()) it else Double.NaN }

        val n = idx.size
        val out = PetroResult(
            DoubleArray(n), DoubleArray(n), DoubleArray(n), DoubleArray(n), DoubleArray(n),
            DoubleArray(n), BooleanArray(n), BooleanArray(n), IntArray(n),
        )
        val densitySpan = (p.matrixDensity - p.fluidDensity).let { if (it == 0.0) 1.0 else it }
        idx.forEachIndexed { j, i ->
            val g = at(gr, i)
            val rb = at(rhob, i)
            val np = at(nphi, i) * neutronScale
            val r = at(rt, i)
            val phd = if (rb.isFinite()) (p.matrixDensity - rb) / densitySpan else Double.NaN
            val phn = if (np.isFinite()) np else Double.NaN

            val vgr = if (g.isFinite()) vshFromIndex(gammaRayIndex(g, p.grClean, p.grShale), p.vshMethod) else Double.NaN
            var vnd = Double.NaN
            if (p.vshSource != VshSource.GR && phd.isFinite() && phn.isFinite()) {
                val dsh = p.neutronShale - (p.matrixDensity - p.densityShale) / densitySpan
                if (abs(dsh) > 1e-6) vnd = ((phn - phd) / dsh).coerceIn(0.0, 1.0)
            }
            val vsh = when (p.vshSource) {
                VshSource.NEUTRON_DENSITY -> vnd
                VshSource.MINIMUM -> if (vgr.isFinite() && vnd.isFinite()) min(vgr, vnd) else if (vgr.isFinite()) vgr else vnd
                VshSource.GR -> vgr
            }
            var pt = when (p.porosityMethod) {
                PorosityMethod.DENSITY -> phd
                PorosityMethod.NEUTRON -> phn
                PorosityMethod.ND_RMS -> if (phd.isFinite() && phn.isFinite()) sqrt((phd * phd + phn * phn) / 2) else Double.NaN
                PorosityMethod.ND_AVERAGE -> if (phd.isFinite() && phn.isFinite()) (phd + phn) / 2 else Double.NaN
            }
            if (pt.isFinite()) pt = pt.coerceIn(0.0, 0.6)
            val pe = if (pt.isFinite() && vsh.isFinite()) max(0.0, pt - vsh * p.shalePorosity) else Double.NaN
            val ph = if (p.swPorosity == SwPorosity.PHIT) pt else pe
            var sw = Double.NaN
            if (ph.isFinite() && r.isFinite() && r > 0) {
                sw = if (ph > 0.02) waterSaturation(p, ph, vsh, r) else 1.0
                sw = if (sw.isFinite()) sw.coerceIn(0.0, 1.0) else Double.NaN
            }
            val net = vsh.isFinite() && pe.isFinite() && vsh <= p.cutoffVsh && pe >= p.cutoffPorosity
            val pay = net && sw.isFinite() && sw <= p.cutoffSw
            val ef = when {
                !vsh.isFinite() -> 0
                vsh <= p.ef1MaxVsh && pe.isFinite() && pe >= p.cutoffPorosity -> 1
                vsh <= p.ef2MaxVsh && pe.isFinite() && pe >= p.cutoffPorosity -> 2
                vsh <= p.ef3MaxVsh -> 3
                else -> 4
            }
            out.depths[j] = base.depths[i]
            out.vsh[j] = vsh
            out.phit[j] = pt
            out.phie[j] = pe
            out.sw[j] = sw
            out.permeability[j] = permeability(p, pe)
            out.net[j] = net
            out.pay[j] = pay
            out.electrofacies[j] = ef
        }
        return out
    }

    private fun empty() = PetroResult(
        DoubleArray(0), DoubleArray(0), DoubleArray(0), DoubleArray(0), DoubleArray(0),
        DoubleArray(0), BooleanArray(0), BooleanArray(0), IntArray(0),
    )
}
