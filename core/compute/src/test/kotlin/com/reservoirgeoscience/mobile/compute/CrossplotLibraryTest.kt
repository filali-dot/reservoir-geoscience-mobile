package com.reservoirgeoscience.mobile.compute

import com.reservoirgeoscience.mobile.compute.CrossplotLibrary.Pole
import com.reservoirgeoscience.mobile.compute.CrossplotLibrary.Settings
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

class CrossplotLibraryTest {
    private val eps = 1e-9

    @Test
    fun wyllieAndRhgAreConsistentWithTheirInverses() {
        val dt = CrossplotLibrary.wyllieDt(0.2, 55.5, 189.0)
        assertEquals(0.2, CrossplotLibrary.wyllieSonicPhi(dt, 55.5, 189.0), eps)
        for (phi in listOf(0.0, 0.1, 0.25, 0.37)) {
            val d = CrossplotLibrary.rhgDt(phi, 55.5, 189.0)
            assertEquals(phi, CrossplotLibrary.rhgSonicPhi(d, 55.5, 189.0), 1e-9)
        }
        assertEquals(55.5, CrossplotLibrary.rhgDt(0.0, 55.5, 189.0), eps)
    }

    @Test
    fun pefAndNeutronLinesJoinTheirPoles() {
        val (r0, p0) = CrossplotLibrary.pefLine(0.0, 2.65, 1.81, 1.0, 0.36)
        assertEquals(2.65, r0, eps); assertEquals(1.81, p0, eps)
        val (r1, p1) = CrossplotLibrary.pefLine(1.0, 2.65, 1.81, 1.0, 0.36)
        assertEquals(1.0, r1, eps); assertEquals(0.36, p1, eps)
        val (rho, n) = CrossplotLibrary.ndLine(0.5, 2.71, 0.0, 1.0, 1.0)
        assertEquals(1.855, rho, eps); assertEquals(0.5, n, eps)
    }

    @Test
    fun overlayIsDrawnOnlyOnMatchingAxesAndUnits() {
        val s = Settings(e01On = true, dtma = "55,5", dtf = "189", rhoma = "2.65", rhof = "1.0", rhg = true)
        val ok = CrossplotLibrary.overlay(s, "DT", "us/ft", "RHOB", "g/cm3")
        assertEquals(2, ok.lines.size)
        assertEquals(41, ok.lines[0].points.size)
        assertEquals(38, ok.lines[1].points.size)
        assertEquals(55.5, ok.lines[0].points[0].x, eps)
        assertEquals(2.65, ok.lines[0].points[0].y, eps)
        // swapped axes: DT on Y
        val sw = CrossplotLibrary.overlay(s, "RHOB", "", "DT", "")
        assertEquals(55.5, sw.lines[0].points[0].y, eps)
        // wrong axes or wrong units: note, no line
        assertTrue(CrossplotLibrary.overlay(s, "GR", "gAPI", "DT", "us/ft").lines.isEmpty())
        val bad = CrossplotLibrary.overlay(s, "DT", "us/m", "RHOB", "g/cm3")
        assertTrue(bad.lines.isEmpty()); assertEquals(1, bad.notes.size)
    }

    @Test
    fun parametersAreNeverSupplied() {
        assertNotNull(CrossplotLibrary.e01Error(Settings()))
        assertNotNull(CrossplotLibrary.d01Error(Settings()))
        assertNotNull(CrossplotLibrary.ndError(Settings(ndRhoF = "1", ndNF = "1")))
        val nd = Settings(ndOn = true, ndRhoF = "1", ndNF = "1", ndRows = listOf(Pole("Sandstone", "2.65", "-0.035"), Pole(), Pole()))
        assertNull(CrossplotLibrary.ndError(nd))
        val o = CrossplotLibrary.overlay(nd, "NPHI", "v/v", "RHOB", "g/cm3")
        assertEquals(1, o.lines.size)
        assertTrue(o.lines[0].label.contains("Sandstone"))
    }
}
