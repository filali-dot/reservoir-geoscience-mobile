package com.reservoirgeoscience.mobile.compute

import com.reservoirgeoscience.mobile.compute.Intelligence.BedIn
import com.reservoirgeoscience.mobile.compute.Intelligence.CoreIn
import com.reservoirgeoscience.mobile.compute.Intelligence.CurveIn
import com.reservoirgeoscience.mobile.compute.Intelligence.Plug
import com.reservoirgeoscience.mobile.compute.Intelligence.TabRow
import com.reservoirgeoscience.mobile.compute.Intelligence.WellIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IntelligenceTest {
    private val d = DoubleArray(10) { 1000.0 + it }

    @Test fun plugsInFractionAreConvertedAndKIsGeometric() {
        val w = WellIn(
            "A-1", 500000.0, 3000000.0, null, null, 120.0, null,
            listOf(CurveIn("RHOB", "g/cc", d, DoubleArray(10) { if (it == 3) 3.4 else 2.4 })),
            listOf(CoreIn(listOf(Plug(1002.0, 0.10, 1.0), Plug(1003.0, 0.20, 100.0)), emptyList(), emptyList())),
        )
        val s = Intelligence.summarize(w)
        assertEquals(15.0, s.phi!!, 1e-9)
        assertEquals(10.0, s.k!!, 1e-9)
        assertEquals(2, s.n)
        assertTrue(s.flags.any { it.startsWith("RHOB: 1 samples > 3.2") })
        assertTrue(s.flags.contains("only 2 plug porosity values"))
        assertTrue(s.flags.contains("no TD MD"))
    }

    @Test fun importedTableWinsAndFaciesAreThicknessWeighted() {
        val beds = listOf(BedIn(100.0, "F1", listOf("sand" to 70, "shale" to 30)), BedIn(300.0, "F2", listOf("shale" to 100)))
        val tab = listOf(TabRow(1001.0, 12.0, "%", 5.0), TabRow(1002.0, 18.0, "%", null), TabRow(1003.0, 0.2, "v/v", 20.0))
        val w = WellIn("B-2 example", null, null, 30.0, 5.0, null, null, emptyList(), listOf(CoreIn(listOf(Plug(1.0, 0.1, null)), tab, beds)))
        val s = Intelligence.summarize(w)
        assertEquals("Imported table", s.src)
        assertEquals((12 + 18 + 20) / 3.0, s.phi!!, 1e-9)
        assertEquals(4.0, s.facT, 1e-9)
        assertEquals(3.0, s.fac["F2"]!!, 1e-9)
        assertEquals(0.7, s.lith["sand"]!!, 1e-9)
        assertEquals(3.3, s.lith["shale"]!!, 1e-9)
        assertTrue(s.ex)
        assertTrue(Intelligence.catKeys(listOf(s), true).isEmpty())
        assertTrue(Intelligence.csv(listOf(s)).lines()[1].startsWith("B-2 example,,,30,5,"))
    }

    @Test fun singleUndescribedBedCountsNothing() {
        val w = WellIn("C", 1.0, 1.0, null, null, 1.0, null, emptyList(), listOf(CoreIn(emptyList(), emptyList(), listOf(BedIn(100.0, "", listOf("sand" to 100))))))
        val s = Intelligence.summarize(w)
        assertEquals(1, s.nb); assertEquals(0.0, s.lithT, 0.0)
        assertEquals("4", Intelligence.f(4.0)); assertEquals("12.35", Intelligence.f(12.3456)); assertEquals("—", Intelligence.f(null))
    }
}
