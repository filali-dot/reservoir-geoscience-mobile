package com.reservoirgeoscience.mobile.io

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringReader

class AllWellsJsonReaderTest {

    // Same structure as "Export all wells" (format v1), fictitious values.
    private val json = """
    {"v":1,"nid":10,"cw":1,"cc":2,"alog":[{"t":"2026-01-01T00:00:00Z","k":"edit","w":"EX-1","m":"x"}],
     "fmap":{"mode":"cf","crs":{"src":"xy","unit":"m","zone":"32","hemi":"N"}},
     "wlid":"abc",
     "wells":[
      {"id":1,"name":"EX-1",
       "cores":[{"id":2,"no":"1","data":{"v":1,"meta":{"well":"EX-1","core":"1","top":1000.5,"assocs":[]},
                 "beds":[{"t":100,"lith":[{"k":"sand","p":100}],"fac":"F1"},{"t":50,"lith":[{"k":"mud","p":100}]}]}}],
       "logs":{
         "wcurves":[
           {"n":"GR","u":"gAPI","d":[1000.0,1000.1524,1000.3048],"v":[45.5,null,80]},
           {"n":"FACIES_OK","u":"_","d":[1000.3048,1000.0],"v":[2,1]}
         ],
         "wtracks":[{"id":"t1","ty":"cv","nm":"GAMMA","hid":0,"w":150,
                     "cv":[{"n":"GR","mn":0,"mx":200,"lg":0,"c":"#2e8b57","f":"left","ds":"","vis":1}]},
                    {"id":"lith","ty":"lith","nm":"LITHOLOGY","hid":0,"w":64,"cv":[]}],
         "wgroups":[],
         "tops":[{"n":"TOP-B","d":1010.2,"c":"#c0392b"},{"n":"TOP-A","d":1001.0,"c":"#2e8b57"}],
         "loc":{"lat":"","lon":"","x":385776,"y":3336564.5,"kb":266.6},
         "cgr":null,"idb":1}},
      {"id":3,"name":"EX-2","cores":[],"logs":{"wcurves":[],"tops":[],"loc":{"x":"","y":"","kb":""}}}
     ]}
    """.trimIndent()

    @Test fun readsWellsCurvesTopsAndLocation() {
        val (summary, wells) = AllWellsJsonReader.readAll(StringReader(json))
        assertEquals(1, summary.formatVersion)
        assertEquals(2, summary.wellCount)
        assertNotNull(summary.mapSettingsJson)
        assertTrue(summary.mapSettingsJson!!.contains("\"zone\":\"32\""))

        val w = wells[0]
        assertEquals("1", w.sourceId)
        assertEquals("EX-1", w.name)
        val gr = w.curve("GR")!!
        assertEquals("gAPI", gr.unit)
        assertEquals(3, gr.size)
        assertTrue(gr.values[1].isNaN())
        assertEquals(80.0, gr.values[2], 0.0)

        val fac = w.curve("FACIES_OK")!!
        assertEquals("", fac.unit)
        assertEquals(1000.0, fac.depths[0], 0.0) // sorted by depth
        assertEquals(1.0, fac.values[0], 0.0)

        assertEquals(listOf("TOP-A", "TOP-B"), w.tops.map { it.name })
        assertEquals(385776.0, w.location.x!!, 0.0)
        assertEquals(266.6, w.location.kb!!, 1e-9)
        assertEquals(null, w.location.latitude)

        assertEquals(2, w.tracks.size)
        assertEquals("GR", w.tracks[0].curves[0].name)
        assertEquals(200.0, w.tracks[0].curves[0].max!!, 0.0)

        assertEquals(1, w.cores.size)
        assertEquals("1", w.cores[0].number)
        assertEquals(1000.5, w.cores[0].top!!, 0.0)
        assertEquals(2, w.cores[0].bedCount)

        val empty = wells[1]
        assertEquals("EX-2", empty.name)
        assertEquals(null, empty.location.x)
        assertTrue(empty.curves.isEmpty())
    }

    @Test fun streamsWellsOneByOne() {
        val names = mutableListOf<String>()
        AllWellsJsonReader.read(StringReader(json)) { names += it.name }
        assertEquals(listOf("EX-1", "EX-2"), names)
    }
}
