package com.reservoirgeoscience.mobile.io

/** A table read from CSV or tab-separated text: one header row, then data rows. */
data class TextTable(val header: List<String>, val rows: List<List<String>>) {
    fun column(name: String): Int = header.indexOfFirst { it.equals(name, ignoreCase = true) }

    fun get(row: Int, name: String): String? = column(name).takeIf { it >= 0 }?.let { rows[row].getOrNull(it) }
}

/**
 * Reads the CSV ("Export CSV": semicolon, quoted fields, decimal comma) and the
 * tab-separated text ("Export Excel") written by the Windows software.
 */
object DelimitedTextReader {

    /** Guesses the separator from the header line: tab, semicolon or comma. */
    fun detectSeparator(text: String): Char {
        val first = text.lineSequence().firstOrNull { it.isNotBlank() } ?: return ';'
        return listOf('\t', ';', ',').maxBy { sep -> first.count { it == sep } }
    }

    fun read(text: String, separator: Char = detectSeparator(text)): TextTable {
        val records = parseRecords(text.removePrefix("\uFEFF"), separator).filter { r -> r.any { it.isNotEmpty() } }
        if (records.isEmpty()) return TextTable(emptyList(), emptyList())
        return TextTable(records.first().map { it.trim() }, records.drop(1))
    }

    /** RFC 4180 style parsing: quotes protect separators and line breaks, "" is a literal quote. */
    private fun parseRecords(text: String, sep: Char): List<List<String>> {
        val out = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { field.append('"'); i++ } else quoted = false
                } else field.append(c)
            } else when (c) {
                '"' -> quoted = true
                sep -> { row.add(field.toString()); field.setLength(0) }
                '\r' -> {}
                '\n' -> { row.add(field.toString()); field.setLength(0); out.add(row); row = mutableListOf() }
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) { row.add(field.toString()); out.add(row) }
        return out
    }

    /** Parses "3069,18" or "3069.18"; returns null for blanks and text. */
    fun parseNumber(s: String?): Double? = s?.trim()?.replace(',', '.')?.takeIf { it.isNotEmpty() }?.toDoubleOrNull()
}
