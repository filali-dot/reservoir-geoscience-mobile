package com.reservoirgeoscience.mobile.compute

import com.reservoirgeoscience.mobile.model.Curve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CrossplotTest {
    @Test fun pairsByNearestDepthWithinHalfMetre() {
        val gr = Curve("GR", "", doubleArrayOf(1000.0, 1001.0, 1002.0, 1010.0), doubleArrayOf(10.0, 20.0, Double.NaN, 40.0))
        val dt = Curve("DT", "", doubleArrayOf(1000.1, 1001.4, 1002.0), doubleArrayOf(60.0, 70.0, 80.0))
        val p = Crossplot.pair(gr, dt)
        assertEquals(listOf(1000.0, 1001.0), p.map { it.depth })   // 1002 has no GR, 1010 has no DT within 0.5 m
        assertEquals(70.0, p[1].y, 0.0)
    }

    @Test fun regressionOnPerfectLine() {
        val pts = (0 until 10).map { XPoint(it.toDouble(), it.toDouble(), 3.0 + 2.0 * it) }
        val r = Crossplot.regression(pts)
        assertNull(r.notAvailable)
        assertEquals(1.0, r.r, 1e-12)
        assertEquals(2.0, r.slope, 1e-12)
        assertEquals(3.0, r.intercept, 1e-12)
        assertEquals("Y = 3.00 + 2.00 · X", r.equation("X", "Y", false, false))
    }

    @Test fun regressionNeedsFivePointsAndVariation() {
        assertEquals("n < 5", Crossplot.regression((0 until 4).map { XPoint(0.0, it.toDouble(), it.toDouble()) }).notAvailable)
        assertEquals("no variation", Crossplot.regression((0 until 6).map { XPoint(0.0, 1.0, it.toDouble()) }).notAvailable)
    }

    @Test fun logAxisDropsNonPositive() {
        val pts = listOf(-1.0, 1.0, 10.0, 100.0, 1000.0, 10000.0).map { XPoint(0.0, it, it) }
        val r = Crossplot.regression(pts, logX = true, logY = true)
        assertEquals(5, r.n)
        assertEquals(1.0, r.slope, 1e-12)
    }
}
