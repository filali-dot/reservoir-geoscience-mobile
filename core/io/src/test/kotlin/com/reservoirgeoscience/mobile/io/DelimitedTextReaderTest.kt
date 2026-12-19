package com.reservoirgeoscience.mobile.io

import org.junit.Assert.assertEquals
import org.junit.Test

class DelimitedTextReaderTest {

    @Test fun readsWindowsCsv() {
        val csv = "\"n\";\"top_m\";\"base_m\";\"thickness_cm\";\"core_condition\";\"facies\"\n" +
            "\"1\";\"3069,18\";\"3070,18\";\"100\";\"good condition\";\"Sandstone; cross-bedded\"\n"
        val t = DelimitedTextReader.read(csv)
        assertEquals(6, t.header.size)
        assertEquals(1, t.rows.size)
        assertEquals(3069.18, DelimitedTextReader.parseNumber(t.get(0, "top_m"))!!, 1e-9)
        assertEquals("Sandstone; cross-bedded", t.get(0, "facies"))
    }

    @Test fun readsExcelTabText() {
        val tsv = "n\ttop_m\tbase_m\n1\t3069,18\t3070,18\n"
        val t = DelimitedTextReader.read(tsv)
        assertEquals('\t', DelimitedTextReader.detectSeparator(tsv))
        assertEquals(3070.18, DelimitedTextReader.parseNumber(t.get(0, "base_m"))!!, 1e-9)
    }
}
