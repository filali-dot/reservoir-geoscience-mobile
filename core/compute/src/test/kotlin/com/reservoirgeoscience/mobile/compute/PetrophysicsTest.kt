package com.reservoirgeoscience.mobile.compute

import com.reservoirgeoscience.mobile.model.Curve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class PetrophysicsTest {
    private val eps = 1e-9

    @Test fun vshMethodsMatchWindowsFormulas() {
        val ig = 0.5
        assertEquals(0.5, Petrophysics.vshFromIndex(ig, VshMethod.LINEAR), eps)
        assertEquals(0.083 * (2.0.pow(1.85) - 1), Petrophysics.vshFromIndex(ig, VshMethod.LARIONOV_TERTIARY), eps)
        assertEquals(0.33 * (2.0 - 1), Petrophysics.vshFromIndex(ig, VshMethod.LARIONOV_OLDER), eps)
        assertEquals(1.7 - Math.sqrt(3.38 - 1.44), Petrophysics.vshFromIndex(ig, VshMethod.CLAVIER), eps)
        assertEquals(0.25, Petrophysics.vshFromIndex(ig, VshMethod.STEIBER), eps)
        assertEquals(1.0, Petrophysics.vshFromIndex(1.7, VshMethod.LINEAR), eps)
        assertEquals(0.0, Petrophysics.vshFromIndex(-0.2, VshMethod.LINEAR), eps)
    }

    @Test fun archieSaturation() {
        val p = PetroParameters(a = 1.0, m = 2.0, n = 2.0, rw = 0.05)
        // Sw = sqrt(0.05 / (0.2^2 * 20)) = 0.25
        assertEquals(0.25, Petrophysics.waterSaturation(p, 0.2, 0.0, 20.0), 1e-12)
    }

    @Test fun simandouxReducesToArchieWithoutShale() {
        val archie = PetroParameters(swModel = SwModel.ARCHIE, n = 2.0)
        val sim = archie.copy(swModel = SwModel.SIMANDOUX)
        assertEquals(
            Petrophysics.waterSaturation(archie, 0.2, 0.0, 20.0),
            Petrophysics.waterSaturation(sim, 0.2, 0.0, 20.0), 1e-12,
        )
    }

    @Test fun timurPermeability() {
        val p = PetroParameters()
        assertEquals((100 * 0.2.pow(2.25) / 0.2).pow(2), Petrophysics.permeability(p, 0.2), 1e-9)
        assertTrue(Petrophysics.permeability(p, 0.0005).isNaN())
    }

    @Test fun fullComputationOnCleanSand() {
        val d = doubleArrayOf(1000.0, 1000.5, 1001.0)
        val gr = Curve("GR", "gAPI", d, doubleArrayOf(30.0, 80.0, 130.0))
        val rhob = Curve("RHOB", "g/cm3", d, doubleArrayOf(2.32, 2.32, 2.55))
        val nphi = Curve("NPHI", "%", d, doubleArrayOf(20.0, 25.0, 35.0)) // percent: converted to v/v
        val rt = Curve("RT", "ohmm", d, doubleArrayOf(20.0, 10.0, 2.0))
        val r = Petrophysics.compute(PetroParameters(), gr, rhob, nphi, rt)

        assertEquals(3, r.depths.size)
        assertEquals(0.0, r.vsh[0], eps)
        val phd = (2.65 - 2.32) / 1.65
        assertEquals((phd + 0.20) / 2, r.phit[0], eps)
        assertEquals(r.phit[0], r.phie[0], eps)
        assertTrue(r.net[0])
        assertTrue(r.pay[0])
        assertEquals(1, r.electrofacies[0])
        assertEquals(1.0, r.vsh[2], eps)
        assertFalse(r.net[2])
        assertEquals(4, r.electrofacies[2])
    }

    @Test fun decimationKeepsSpikes() {
        val n = 1000
        val d = DoubleArray(n) { 1000.0 + it * 0.1 }
        val v = DoubleArray(n) { if (it == 500) 999.0 else 50.0 }
        val bins = Decimation.minMax(Curve("GR", "", d, v), 1000.0, 1100.0, 10)
        assertEquals(10, bins.size)
        assertEquals(999.0, bins.maxOf { it.max }, eps)
        assertEquals(50.0, bins.minOf { it.min }, eps)
    }
}

class PetroSummaryTest {
    @Test fun zonesAndSummary() {
        val d = DoubleArray(11) { 1000.0 + it }          // 1000..1010, 1 m step
        val gr = Curve("GR", "gAPI", d, DoubleArray(11) { if (it < 5) 30.0 else 130.0 })
        val rhob = Curve("RHOB", "g/cm3", d, DoubleArray(11) { 2.32 })
        val nphi = Curve("NPHI", "v/v", d, DoubleArray(11) { 0.20 })
        val rt = Curve("RT", "ohmm", d, DoubleArray(11) { 20.0 })
        val r = Petrophysics.compute(PetroParameters(), gr, rhob, nphi, rt)
        val zones = PetroSummary.zones(r, listOf(com.reservoirgeoscience.mobile.model.Top("B", 1005.0), com.reservoirgeoscience.mobile.model.Top("A", 1000.0)))
        assertEquals(listOf("Whole interval", "A", "B"), zones.map { it.name })
        val a = PetroSummary.summarize(r, zones[1])          // 1000 <= d < 1005: 5 clean samples
        assertEquals(5, a.samples)
        assertEquals(5.0, a.gross, 1e-9)                     // 5 samples of 1 m
        assertEquals(a.gross, a.net, 1e-9)
        assertEquals(0.0, a.avgVsh, 1e-9)
        val b = PetroSummary.summarize(r, zones[2])
        assertEquals(0.0, b.net, 1e-9)
        assertTrue(b.avgPhie.isNaN())
    }

    @Test fun grP5P95() {
        val v = DoubleArray(100) { it.toDouble() }
        val (lo, hi) = PetroSummary.grCleanShale(Curve("GR", "", DoubleArray(100) { it.toDouble() }, v))!!
        assertEquals(5.0, lo, 0.0)
        assertEquals(95.0, hi, 0.0)
    }
}
