package com.reservoirgeoscience.mobile.compute

import com.reservoirgeoscience.mobile.model.Curve
import com.reservoirgeoscience.mobile.model.Top
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CorrelationTest {
    private val w1 = listOf(Top("TOP_A", 2010.0, "#ff0000"), Top("TOP_B", 2050.0))
    private val w2 = listOf(Top("TOP_B", 2130.0), Top("TOP_A", 2095.0), Top("TOP_C", 2200.0))

    @Test
    fun topNamesAreSortedAndCounted() {
        val t = Correlation.topNames(listOf(w1, w2))
        assertEquals(listOf("TOP_A", "TOP_B", "TOP_C"), t.map { it.name })
        assertEquals(listOf(2, 2, 1), t.map { it.wells })
        assertEquals(2010.0, t[0].minDepth, 0.0)
    }

    @Test
    fun flattenAndAutoFit() {
        assertEquals(0.0, Correlation.reference(w1, null)!!, 0.0)
        assertEquals(2050.0, Correlation.reference(w1, "TOP_B")!!, 0.0)
        assertNull(Correlation.reference(w1, "TOP_C"))
        // flattened on TOP_B: TOP_A is at -40 and -35, shown tops A,B → -40..0 → -65..25
        val fit = Correlation.autoFit(listOf(Triple(2050.0, w1, null), Triple(2130.0, w2, null)), setOf("TOP_A", "TOP_B"))
        assertEquals(-65.0, fit.first, 0.0)
        assertEquals(25.0, fit.second, 0.0)
        // MD: 2010..2130 → 1985..2155
        val md = Correlation.autoFit(listOf(Triple(0.0, w1, null), Triple(0.0, w2, null)), setOf("TOP_A", "TOP_B"))
        assertEquals(1985.0, md.first, 0.0)
        assertEquals(2155.0, md.second, 0.0)
    }

    @Test
    fun gridStepAndScales() {
        assertEquals(10, Correlation.gridStep(4.0))
        assertEquals(50, Correlation.gridStep(0.8))
        assertEquals(200, Correlation.gridStep(0.01))
        val gr = Correlation.defaultScale("GR", 0, emptyList())
        assertEquals(0.0, gr.left, 0.0); assertEquals(150.0, gr.right, 0.0); assertEquals("#2e7d32", gr.color)
        val rt = Correlation.defaultScale("RESD", 1, emptyList())
        assertTrue(rt.log); assertEquals(0.2, rt.left, 0.0); assertEquals(2000.0, rt.right, 0.0)
        val v = DoubleArray(101) { it.toDouble() }
        val other = Correlation.defaultScale("XYZ", 2, listOf(Curve("XYZ", "", DoubleArray(101) { it.toDouble() }, v)))
        // every third sample: 0,3,…,99 (34 values); P1 → index 0, P99 → index floor(.99·33)=32 → 96
        assertEquals(0.0, other.left, 0.0); assertEquals(96.0, other.right, 0.0)
    }

    @Test
    fun codedBlocksAndIntervals() {
        val d = DoubleArray(10) { 100.0 + it * 0.5 }
        val v = doubleArrayOf(1.0, 1.0, 1.0, 2.0, 2.0, Double.NaN, 5.0, 5.0, 5.0, 5.0)
        val b = Correlation.blocks(Curve("FACIES_DEV_OK", "", d, v), 0.0, 1000.0)
        assertEquals(listOf(1, 2, 5), b.map { it.code })
        assertEquals(99.75, b[0].top, 1e-9); assertEquals(101.25, b[0].base, 1e-9)
        assertEquals("DEV", Correlation.shortName("FACIES_DEV_OK"))
        assertEquals("#FFFF00", Correlation.codeColor("FACIES_DEV_OK", 5))
        val iv = Correlation.intervals(w2, setOf("TOP_A", "TOP_B", "TOP_C"))
        assertEquals(35.0, iv[0].thickness!!, 1e-9)
        assertEquals(70.0, iv[1].thickness!!, 1e-9)
        assertNull(iv[2].thickness)
    }
}
