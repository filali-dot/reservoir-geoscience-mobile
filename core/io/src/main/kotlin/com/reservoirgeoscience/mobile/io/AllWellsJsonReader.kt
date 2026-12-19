package com.reservoirgeoscience.mobile.io

import com.google.gson.JsonParser
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.reservoirgeoscience.mobile.model.CoreSummary
import com.reservoirgeoscience.mobile.model.Curve
import com.reservoirgeoscience.mobile.model.Top
import com.reservoirgeoscience.mobile.model.Track
import com.reservoirgeoscience.mobile.model.TrackCurve
import com.reservoirgeoscience.mobile.model.Well
import com.reservoirgeoscience.mobile.model.WellLocation
import java.io.Reader

/** Project-level information found next to the wells in "Export all wells". */
data class AllWellsSummary(
    val formatVersion: Int?,
    val wellCount: Int,
    /** Raw JSON of the map settings (fmap), including the coordinate system (fmap.crs). */
    val mapSettingsJson: String?,
)

/**
 * Streaming reader for the JSON written by "Export all wells" in the
 * Reservoir Geoscience Windows software.
 *
 * The file can reach tens of megabytes, so it is never loaded whole: wells are
 * read one at a time and handed to [onWell] (for example to store them in the
 * database) before the next one is read.
 *
 * Structure (format v1): { v, nid, cw, cc, alog, fmap, wlid,
 *   wells: [ { id, name, logs: { wcurves, wtracks, wgroups, tops, loc, cgr, idb },
 *              cores: [ { id, no, data: { v, meta, beds } } ] } ] }
 */
object AllWellsJsonReader {

    fun read(source: Reader, onWell: (Well) -> Unit): AllWellsSummary {
        val r = JsonReader(source)
        r.isLenient = true
        var version: Int? = null
        var count = 0
        var fmap: String? = null
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "v" -> version = r.nextIntOrNull()
                "fmap" -> fmap = JsonParser.parseReader(r).toString()
                "wells" -> {
                    r.beginArray()
                    while (r.hasNext()) {
                        onWell(readWell(r))
                        count++
                    }
                    r.endArray()
                }
                else -> r.skipValue()
            }
        }
        r.endObject()
        return AllWellsSummary(version, count, fmap)
    }

    /** Convenience for small files and tests: returns every well in memory. */
    fun readAll(source: Reader): Pair<AllWellsSummary, List<Well>> {
        val wells = mutableListOf<Well>()
        val summary = read(source) { wells += it }
        return summary to wells
    }

    private fun readWell(r: JsonReader): Well {
        var id: String? = null
        var name = ""
        var curves: List<Curve> = emptyList()
        var tops: List<Top> = emptyList()
        var tracks: List<Track> = emptyList()
        var location = WellLocation()
        var cores: List<CoreSummary> = emptyList()
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "id" -> id = r.nextScalarString()
                "name" -> name = r.nextScalarString() ?: ""
                "logs" -> {
                    if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue }
                    r.beginObject()
                    while (r.hasNext()) {
                        when (r.nextName()) {
                            "wcurves" -> curves = r.readArray { readCurve(it) }.filterNotNull()
                            "tops" -> tops = r.readArray { readTop(it) }.filterNotNull()
                            "wtracks" -> tracks = r.readArray { readTrack(it) }
                            "loc" -> location = readLocation(r)
                            else -> r.skipValue()
                        }
                    }
                    r.endObject()
                }
                "cores" -> cores = r.readArray { readCore(it) }
                else -> r.skipValue()
            }
        }
        r.endObject()
        return Well(id, name, location, curves, tops.sortedBy { it.depth }, tracks, cores)
    }

    private fun readCurve(r: JsonReader): Curve? {
        var n = ""
        var u = ""
        var d = DoubleArray(0)
        var v = DoubleArray(0)
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "n" -> n = r.nextScalarString() ?: ""
                "u" -> u = r.nextScalarString() ?: ""
                "d" -> d = r.readDoubleArray()
                "v" -> v = r.readDoubleArray()
                else -> r.skipValue()
            }
        }
        r.endObject()
        if (n.isEmpty() || d.size != v.size) return null
        return sortedCurve(n, if (u == "_") "" else u, d, v)
    }

    /** Drops samples without depth and sorts by depth (the viewer and xpNear need sorted depths). */
    private fun sortedCurve(name: String, unit: String, d: DoubleArray, v: DoubleArray): Curve {
        val idx = d.indices.filter { !d[it].isNaN() }
        val sorted = if (idx.size == d.size && (1 until d.size).all { d[it - 1] <= d[it] }) idx
        else idx.sortedBy { d[it] }
        return Curve(
            name, unit,
            DoubleArray(sorted.size) { d[sorted[it]] },
            DoubleArray(sorted.size) { v[sorted[it]] },
        )
    }

    private fun readTop(r: JsonReader): Top? {
        var n = ""
        var d = Double.NaN
        var c: String? = null
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "n" -> n = r.nextScalarString() ?: ""
                "d" -> d = r.nextDoubleOrNaN()
                "c" -> c = r.nextScalarString()
                else -> r.skipValue()
            }
        }
        r.endObject()
        return if (d.isNaN()) null else Top(n, d, c)
    }

    private fun readTrack(r: JsonReader): Track {
        var id = ""
        var ty = ""
        var nm = ""
        var w: Int? = null
        var hid = false
        var cv: List<TrackCurve> = emptyList()
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "id" -> id = r.nextScalarString() ?: ""
                "ty" -> ty = r.nextScalarString() ?: ""
                "nm" -> nm = r.nextScalarString() ?: ""
                "w" -> w = r.nextDoubleOrNaN().takeIf { !it.isNaN() }?.toInt()
                "hid" -> hid = r.nextTruthy()
                "cv" -> cv = r.readArray { readTrackCurve(it) }
                else -> r.skipValue()
            }
        }
        r.endObject()
        return Track(id, ty, nm, w, hid, cv)
    }

    private fun readTrackCurve(r: JsonReader): TrackCurve {
        var n = ""
        var mn: Double? = null
        var mx: Double? = null
        var lg = false
        var c: String? = null
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "n" -> n = r.nextScalarString() ?: ""
                "mn" -> mn = r.nextDoubleOrNaN().takeIf { !it.isNaN() }
                "mx" -> mx = r.nextDoubleOrNaN().takeIf { !it.isNaN() }
                "lg" -> lg = r.nextTruthy()
                "c" -> c = r.nextScalarString()
                else -> r.skipValue()
            }
        }
        r.endObject()
        return TrackCurve(n, mn, mx, lg, c)
    }

    private fun readLocation(r: JsonReader): WellLocation {
        if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); return WellLocation() }
        var x: Double? = null
        var y: Double? = null
        var kb: Double? = null
        var lat: Double? = null
        var lon: Double? = null
        r.beginObject()
        while (r.hasNext()) {
            val name = r.nextName()
            val value = r.nextDoubleOrNaN().takeIf { !it.isNaN() }
            when (name) {
                "x" -> x = value
                "y" -> y = value
                "kb" -> kb = value
                "lat" -> lat = value
                "lon" -> lon = value
            }
        }
        r.endObject()
        return WellLocation(x, y, kb, lat, lon)
    }

    private fun readCore(r: JsonReader): CoreSummary {
        val obj = JsonParser.parseReader(r)
        if (!obj.isJsonObject) return CoreSummary(null, "", null, 0, obj.toString())
        val o = obj.asJsonObject
        val data = o.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
        val meta = data?.get("meta")?.takeIf { it.isJsonObject }?.asJsonObject
        val beds = data?.get("beds")?.takeIf { it.isJsonArray }?.asJsonArray
        val top = meta?.get("top")?.takeIf { it.isJsonPrimitive }?.asString?.replace(',', '.')?.toDoubleOrNull()
        return CoreSummary(
            sourceId = o.get("id")?.takeIf { it.isJsonPrimitive }?.asString,
            number = o.get("no")?.takeIf { it.isJsonPrimitive }?.asString ?: "",
            top = top,
            bedCount = beds?.size() ?: 0,
            rawJson = o.toString(),
        )
    }

    // ---- JsonReader helpers -------------------------------------------------

    private inline fun <T> JsonReader.readArray(item: (JsonReader) -> T): List<T> {
        if (peek() != JsonToken.BEGIN_ARRAY) { skipValue(); return emptyList() }
        val out = ArrayList<T>()
        beginArray()
        while (hasNext()) out += item(this)
        endArray()
        return out
    }

    private fun JsonReader.readDoubleArray(): DoubleArray {
        if (peek() != JsonToken.BEGIN_ARRAY) { skipValue(); return DoubleArray(0) }
        var buf = DoubleArray(1024)
        var n = 0
        beginArray()
        while (hasNext()) {
            if (n == buf.size) buf = buf.copyOf(n * 2)
            buf[n++] = nextDoubleOrNaN()
        }
        endArray()
        return buf.copyOf(n)
    }

    /** Numbers, numeric strings (also with a decimal comma) and null; anything else gives NaN. */
    private fun JsonReader.nextDoubleOrNaN(): Double = when (peek()) {
        JsonToken.NUMBER -> nextDouble()
        JsonToken.STRING -> nextString().trim().replace(',', '.').toDoubleOrNull() ?: Double.NaN
        JsonToken.NULL -> { nextNull(); Double.NaN }
        else -> { skipValue(); Double.NaN }
    }

    private fun JsonReader.nextIntOrNull(): Int? = nextDoubleOrNaN().takeIf { !it.isNaN() }?.toInt()

    private fun JsonReader.nextScalarString(): String? = when (peek()) {
        JsonToken.STRING, JsonToken.NUMBER -> nextString()
        JsonToken.BOOLEAN -> nextBoolean().toString()
        JsonToken.NULL -> { nextNull(); null }
        else -> { skipValue(); null }
    }

    private fun JsonReader.nextTruthy(): Boolean = when (peek()) {
        JsonToken.BOOLEAN -> nextBoolean()
        JsonToken.NUMBER -> nextDouble() != 0.0
        JsonToken.STRING -> nextString().let { it == "1" || it.equals("true", true) }
        JsonToken.NULL -> { nextNull(); false }
        else -> { skipValue(); false }
    }
}
