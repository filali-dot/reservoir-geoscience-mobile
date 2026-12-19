package com.reservoirgeoscience.mobile.io

import com.reservoirgeoscience.mobile.model.Curve
import java.io.BufferedReader
import java.io.Reader

/** One header line of a LAS section: `MNEM.UNIT  DATA : DESCRIPTION`. */
data class LasHeaderItem(
    val mnemonic: String,
    val unit: String,
    val value: String,
    val description: String,
)

/** A facies code from the Windows LAS ~OTHER section: `FACIES <code> = <label> | <name> | <color>`. */
data class FaciesCode(val code: Int, val label: String, val name: String, val color: String)

data class LasFile(
    val version: String,
    val wrapped: Boolean,
    val well: List<LasHeaderItem>,
    val curveInfo: List<LasHeaderItem>,
    val parameters: List<LasHeaderItem>,
    val curves: List<Curve>,
    val other: List<String>,
    /** Discrete-curve dictionaries, e.g. "LITH" -> {1: "Sandstone / sand", ...}. */
    val codeTables: Map<String, Map<Int, String>>,
    val faciesCodes: List<FaciesCode>,
) {
    fun wellValue(mnemonic: String): String? =
        well.firstOrNull { it.mnemonic.equals(mnemonic, ignoreCase = true) }?.value?.takeIf { it.isNotBlank() }

    val wellName: String? get() = wellValue("WELL")
    val nullValue: Double? get() = wellValue("NULL")?.toDoubleOrNull()
}

class LasFormatException(message: String) : Exception(message)

/**
 * Reader for LAS 2.0 files (CWLS), wrapped or not, including the files written
 * by the Reservoir Geoscience Windows software (discrete curves and their code
 * tables in ~OTHER). The first curve is the depth index.
 */
object LasReader {

    fun read(reader: Reader): LasFile {
        val version = mutableListOf<LasHeaderItem>()
        val well = mutableListOf<LasHeaderItem>()
        val curveInfo = mutableListOf<LasHeaderItem>()
        val params = mutableListOf<LasHeaderItem>()
        val other = mutableListOf<String>()
        val data = ArrayList<Double>(1 shl 16)
        var section = ' '

        BufferedReader(reader).useLines { lines ->
            for (raw in lines) {
                val line = raw.trimEnd()
                if (line.isBlank()) continue
                if (line.startsWith("~")) {
                    section = line.getOrElse(1) { ' ' }.uppercaseChar()
                    continue
                }
                if (section != 'O' && line.trimStart().startsWith("#")) continue
                when (section) {
                    'V' -> parseHeader(line)?.let(version::add)
                    'W' -> parseHeader(line)?.let(well::add)
                    'C' -> parseHeader(line)?.let(curveInfo::add)
                    'P' -> parseHeader(line)?.let(params::add)
                    'O' -> other.add(line)
                    'A' -> for (token in line.trim().split(WHITESPACE)) {
                        data.add(token.replace(',', '.').toDoubleOrNull() ?: Double.NaN)
                    }
                }
            }
        }

        val vers = version.firstOrNull { it.mnemonic.equals("VERS", true) }?.value ?: ""
        if (vers.startsWith("3")) throw LasFormatException("LAS $vers is not supported yet; export LAS 2.0.")
        val wrapped = version.firstOrNull { it.mnemonic.equals("WRAP", true) }?.value.equals("YES", true)
        if (curveInfo.isEmpty()) throw LasFormatException("No ~CURVE section found.")

        val n = curveInfo.size
        if (data.size % n != 0) {
            throw LasFormatException("~ASCII holds ${data.size} values, not a multiple of $n curves.")
        }
        val rows = data.size / n
        val nul = well.firstOrNull { it.mnemonic.equals("NULL", true) }?.value?.toDoubleOrNull()
        val columns = Array(n) { DoubleArray(rows) }
        for (r in 0 until rows) for (c in 0 until n) {
            val v = data[r * n + c]
            columns[c][r] = if (nul != null && kotlin.math.abs(v - nul) < 1e-6) Double.NaN else v
        }
        val depth = columns[0]
        val curves = (1 until n).map { c ->
            Curve(curveInfo[c].mnemonic, curveInfo[c].unit, depth, columns[c])
        }

        return LasFile(
            version = vers,
            wrapped = wrapped,
            well = well,
            curveInfo = curveInfo,
            parameters = params,
            curves = curves,
            other = other,
            codeTables = parseCodeTables(other),
            faciesCodes = parseFaciesCodes(other),
        )
    }

    /** Parses `MNEM.UNIT  DATA : DESCRIPTION`. The unit ends at the first space after the dot. */
    internal fun parseHeader(line: String): LasHeaderItem? {
        val dot = line.indexOf('.')
        if (dot < 0) return null
        val mnemonic = line.substring(0, dot).trim()
        if (mnemonic.isEmpty()) return null
        val rest = line.substring(dot + 1)
        val space = rest.indexOf(' ')
        val unit = if (space < 0) rest.substringBefore(':').trim() else rest.substring(0, space).trim()
        val afterUnit = if (space < 0) "" else rest.substring(space)
        val colon = afterUnit.lastIndexOf(':')
        val value = (if (colon < 0) afterUnit else afterUnit.substring(0, colon)).trim()
        val description = if (colon < 0) "" else afterUnit.substring(colon + 1).trim()
        return LasHeaderItem(mnemonic, unit.substringBefore(':').trim(), value, description)
    }

    private val CODE_LINE = Regex("""^\s*([A-Za-z_][A-Za-z0-9_]*) codes:\s*(.*)$""")
    private val CODE_ITEM = Regex("""^\s*(-?\d+)\s*=\s*(.*?)\s*$""")
    private val FACIES_LINE = Regex("""^\s*FACIES\s+(-?\d+)\s*=\s*(.*)$""")

    internal fun parseCodeTables(other: List<String>): Map<String, Map<Int, String>> {
        val tables = LinkedHashMap<String, Map<Int, String>>()
        for (line in other) {
            val m = CODE_LINE.matchEntire(line) ?: continue
            val key = m.groupValues[1]
            if (key == "FACIES") continue
            val entries = LinkedHashMap<Int, String>()
            for (item in m.groupValues[2].split(';')) {
                val im = CODE_ITEM.matchEntire(item) ?: continue
                entries[im.groupValues[1].toInt()] = im.groupValues[2]
            }
            tables[key] = entries
        }
        return tables
    }

    internal fun parseFaciesCodes(other: List<String>): List<FaciesCode> = other.mapNotNull { line ->
        val m = FACIES_LINE.matchEntire(line) ?: return@mapNotNull null
        val parts = m.groupValues[2].split('|').map { it.trim() }
        FaciesCode(
            code = m.groupValues[1].toInt(),
            label = parts.getOrElse(0) { "" },
            name = parts.getOrElse(1) { "" },
            color = parts.getOrElse(2) { "" },
        )
    }

    private val WHITESPACE = Regex("\\s+")
}
