package com.reservoirgeoscience.mobile.io

import com.reservoirgeoscience.mobile.model.Bed
import com.reservoirgeoscience.mobile.model.LithPart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreJsonTest {
    private val allWellsCore = """
        {"id":520,"no":"1","data":{"v":1,"meta":{"well":"AHM-2","core":"1","top":3051.51,"zoom":1.4,"xp":{"tab":"plot"},
         "facTable":[{"label":"F3","code":3,"name":"Laminated","color":"#123456"}]},
         "beds":[{"t":100,"fac":"F3","base":"erosive","lith":[{"k":"sand","p":70},{"k":"silt","p":30},{"k":"","p":0}],
          "gb":"m","gt":"f","col":"grey","hc":"trace","bi":2,"feat":["xtrough","ophio"],"note":"Fining up",
          "env":"","form":"","evo":"grad","smp":["P"],"photo":"","lame":"","fd":{"xtrough":[0.1,0.4]},"vs":"","vsd":"","vsn":""},
          {"t":"25,5","lith":[{"k":"mud","p":100}]}]}}
    """.trimIndent()

    @Test
    fun readsAnAllWellsCore() {
        val c = CoreJson.read(allWellsCore)
        assertEquals("AHM-2", c.well)
        assertEquals("1", c.core)
        assertEquals(3051.51, c.top, 1e-9)
        assertEquals(2, c.beds.size)
        val b = c.beds[0]
        assertEquals(listOf(LithPart("sand", 70), LithPart("silt", 30), LithPart("", 0)), b.lith)
        assertEquals(listOf("xtrough", "ophio"), b.feat)
        assertEquals("Sandstone / sand 70 % / Siltstone 30 %", b.lithText())
        assertEquals(25.5, c.beds[1].t, 1e-9)
        assertEquals(3052.765, c.base, 1e-9)
        assertEquals(0.3 to 0.45, b.widths())
        assertEquals("#123456", c.faciesTable().single().color)
    }

    @Test
    fun writesTheWindowsJsonButtonFormatAndKeepsUnknownFields() {
        val c = CoreJson.read(allWellsCore)
        val edited = c.copy(beds = c.beds + Bed(t = 40.0, fac = "F7", lith = listOf(LithPart("lime", 100), LithPart(), LithPart())))
        val text = CoreJson.write(edited)
        assertTrue(text.startsWith("{\"v\":1,\"meta\":"))
        assertTrue(text.contains("\"fd\":{\"xtrough\":[0.1,0.4]}"))
        assertTrue(text.contains("\"xp\":{\"tab\":\"plot\"}"))
        assertTrue(text.contains("\"t\":100,"))
        val back = CoreJson.read(text)
        assertEquals(3, back.beds.size)
        assertEquals(c.beds[0].copy(extraJson = null), back.beds[0].copy(extraJson = null))
        // F7 gets code 7 from its digits, F3 keeps its table entry
        assertEquals(listOf("F3" to 3, "F7" to 7), back.faciesTable().map { it.label to it.code })
    }
}
