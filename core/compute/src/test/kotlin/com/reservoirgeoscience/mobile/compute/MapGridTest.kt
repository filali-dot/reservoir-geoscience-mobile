package com.reservoirgeoscience.mobile.compute

import com.reservoirgeoscience.mobile.model.WellLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapGridTest {
    @Test
    fun coordsInKm() {
        val c = MapGrid.coords(listOf(WellLocation(x = 1000.0, y = 2500.0), null))
        assertEquals(1.0, c.points[0]!!.x, 0.0); assertEquals(2.5, c.points[0]!!.y, 0.0)
        assertNull(c.points[1]); assertFalse(c.mixed)
    }

    @Test
    fun idwHullAndGrid() {
        val pts = listOf(MapGrid.V(0.0, 0.0, 10.0), MapGrid.V(10.0, 0.0, 20.0), MapGrid.V(0.0, 10.0, 30.0), MapGrid.V(10.0, 10.0, 40.0))
        assertEquals(10.0, MapGrid.idw(pts, 0.0, 0.0), 0.0)
        assertEquals(25.0, MapGrid.idw(pts, 5.0, 5.0), 1e-9)
        val h = MapGrid.hull(pts.map { MapGrid.P(it.x, it.y) } + MapGrid.P(5.0, 5.0))
        assertEquals(4, h.size)
        assertTrue(MapGrid.inside(h, 5.0, 5.0)); assertFalse(MapGrid.inside(h, 11.0, 5.0))
        val f = MapGrid.frame(pts.map { MapGrid.P(it.x, it.y) })
        assertEquals(-2.0, f.x0, 1e-9); assertEquals(12.0, f.x1, 1e-9)
        val g = MapGrid.grid(pts, f, 50)!!
        assertNull(g.values[0]) // corner outside the enlarged hull
        assertNotNull(g.values[25 + 50 * 25])
        val loo = MapGrid.leaveOneOut(pts)!!
        assertTrue(loo.rmseIdw > 0)
        assertEquals(0xFF313695.toInt(), MapGrid.color(0.0))
        assertEquals(1.0, MapGrid.scaleBarKm(14.0), 0.0)
    }
}
