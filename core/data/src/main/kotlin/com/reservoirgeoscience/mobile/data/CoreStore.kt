package com.reservoirgeoscience.mobile.data

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.reservoirgeoscience.mobile.io.CoreJson
import com.reservoirgeoscience.mobile.model.Bed
import com.reservoirgeoscience.mobile.model.CoreDescription
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Base64
import java.util.UUID

/** A core in the list of a well. */
data class CoreItem(val id: Long, val number: String, val top: Double?, val bedCount: Int, val editedOnPhone: Boolean)

/**
 * Core descriptions: read, save, create, import and export in the JSON of the
 * Windows software.
 *
 * Photos are not kept inside the database row (an Android row cannot exceed
 * about 2 MB): a bed photo is saved as a file and the bed keeps a reference
 * "rgphoto:<file>". On export the photo goes back into the bed as a data URL,
 * as Windows stores it.
 */
class CoreStore(private val db: GeoscienceDatabase, private val photoDir: File) {
    private val dao = db.dao()

    suspend fun cores(wellId: Long): List<CoreItem> = dao.cores(wellId).map {
        CoreItem(it.id, it.number, it.topDepth, it.bedCount, isEdited(it.rawJson))
    }

    suspend fun load(coreId: Long): CoreDescription? = withContext(Dispatchers.IO) {
        val e = dao.core(coreId) ?: return@withContext null
        val well = dao.well(e.wellId)?.name ?: ""
        val d = e.rawJson?.let { runCatching { CoreJson.read(it) }.getOrNull() } ?: CoreDescription(core = e.number, top = e.topDepth ?: 0.0)
        d.copy(well = d.well.ifEmpty { well }, core = d.core.ifEmpty { e.number })
    }

    suspend fun save(coreId: Long, d: CoreDescription) = withContext(Dispatchers.IO) {
        val e = dao.core(coreId) ?: return@withContext
        dao.updateCore(e.copy(number = d.core, topDepth = d.top, bedCount = d.beds.size, rawJson = wrap(e.sourceId, d)))
    }

    /** New empty core (one 100 cm sandstone bed, as "New log" in Windows). */
    suspend fun create(wellId: Long, number: String, top: Double): Long = withContext(Dispatchers.IO) {
        val well = dao.well(wellId)?.name ?: ""
        val d = CoreDescription(well = well, core = number, top = top, beds = listOf(Bed(t = 100.0)))
        dao.insertCore(CoreEntity(wellId = wellId, sourceId = null, number = number, topDepth = top, bedCount = 1, rawJson = wrap(null, d)))
    }

    suspend fun delete(coreId: Long) = withContext(Dispatchers.IO) {
        val e = dao.core(coreId) ?: return@withContext
        dao.deleteCore(coreId)
        e.rawJson?.let { refs(it).forEach { r -> photoFile(r)?.delete() } }
    }

    /** Imports a core JSON of Windows (JSON button) into the well. Returns the new core id. */
    suspend fun import(wellId: Long, text: String): Long = withContext(Dispatchers.IO) {
        val d = CoreJson.read(externalize(text))
        val well = dao.well(wellId)?.name ?: ""
        val c = d.copy(well = well)
        dao.insertCore(CoreEntity(wellId = wellId, sourceId = null, number = c.core, topDepth = c.top, bedCount = c.beds.size, rawJson = wrap(null, c)))
    }

    /** The core as the Windows JSON button writes it, photos embedded. */
    suspend fun export(coreId: Long): String = withContext(Dispatchers.IO) {
        val d = load(coreId) ?: error("Core not found")
        val o = CoreJson.toJsonObject(d)
        o.getAsJsonArray("beds").forEach { b ->
            val bo = b.asJsonObject
            for (k in PHOTO_KEYS) bo.get(k)?.takeIf { it.isJsonPrimitive }?.asString?.let { v ->
                if (v.startsWith(REF)) bo.addProperty(k, dataUrl(v))
            }
        }
        com.google.gson.GsonBuilder().disableHtmlEscaping().create().toJson(o)
    }

    /**
     * The core for the Windows Core sheet engine: the export JSON with the
     * sheet layout forced, the well tops and, when the core has none, the well
     * log curves (clipped to the core interval ±2 m) so that the gamma-ray
     * column is drawn as in Windows.
     */
    suspend fun sheetDocument(coreId: Long, tops: List<com.reservoirgeoscience.mobile.model.Top>, curves: List<com.reservoirgeoscience.mobile.model.Curve>): String =
        withContext(Dispatchers.IO) {
            val o = com.google.gson.JsonParser.parseString(export(coreId)).asJsonObject
            val meta = o.getAsJsonObject("meta") ?: JsonObject().also { o.add("meta", it) }
            meta.addProperty("layout", "sheet")
            val top = meta.get("top")?.takeIf { it.isJsonPrimitive }?.asDouble ?: 0.0
            val base = top + o.getAsJsonArray("beds").sumOf { b -> b.asJsonObject.get("t")?.asDouble ?: 0.0 } / 100
            val hasTops = meta.get("tops")?.let { it.isJsonArray && it.asJsonArray.size() > 0 } == true
            if (!hasTops && tops.isNotEmpty()) meta.add("tops", com.google.gson.JsonArray().apply {
                tops.forEach { t -> add(JsonObject().apply { addProperty("n", t.name); addProperty("d", t.depth); t.color?.let { addProperty("c", it) } }) }
            })
            val hasCurves = meta.get("wcurves")?.let { it.isJsonArray && it.asJsonArray.size() > 0 } == true
            if (!hasCurves && curves.isNotEmpty()) meta.add("wcurves", com.google.gson.JsonArray().apply {
                for (c in curves) {
                    val d = com.google.gson.JsonArray()
                    val v = com.google.gson.JsonArray()
                    for (i in 0 until c.size) {
                        val z = c.depths[i]
                        if (z < top - 2 || z > base + 2) continue
                        d.add(z)
                        if (c.values[i].isNaN()) v.add(com.google.gson.JsonNull.INSTANCE) else v.add(c.values[i])
                    }
                    if (d.size() > 1) add(JsonObject().apply { addProperty("n", c.name); addProperty("u", c.unit); add("d", d); add("v", v) })
                }
            })
            com.google.gson.GsonBuilder().disableHtmlEscaping().serializeSpecialFloatingPointValues().create().toJson(o)
        }

    /** Saves a JPEG and returns the reference to put in Bed.photo. */
    suspend fun savePhoto(jpeg: ByteArray): String = withContext(Dispatchers.IO) {
        photoDir.mkdirs()
        val name = UUID.randomUUID().toString() + ".jpg"
        File(photoDir, name).writeBytes(jpeg)
        REF + name
    }

    fun photoFile(ref: String): File? =
        if (ref.startsWith(REF)) File(photoDir, ref.removePrefix(REF)).takeIf { it.name.isNotEmpty() && !it.name.contains('/') } else null

    /**
     * Replaces the data-URL photos of a core JSON (any of the accepted shapes)
     * with file references. Used for imports, so rows stay small.
     */
    fun externalize(text: String): String {
        if (!text.contains("data:image/")) return text
        val root = JsonParser.parseString(text)
        if (!root.isJsonObject) return text
        val o = root.asJsonObject
        val data = o.get("data")?.takeIf { it.isJsonObject }?.asJsonObject ?: o
        data.get("beds")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { b ->
            if (!b.isJsonObject) return@forEach
            val bo = b.asJsonObject
            for (k in PHOTO_KEYS) {
                val v = bo.get(k)?.takeIf { it.isJsonPrimitive }?.asString ?: continue
                if (v.startsWith("data:image/")) {
                    val bytes = runCatching { Base64.getDecoder().decode(v.substringAfter(",")) }.getOrNull() ?: continue
                    photoDir.mkdirs()
                    val ext = if (v.startsWith("data:image/png")) ".png" else ".jpg"
                    val name = UUID.randomUUID().toString() + ext
                    File(photoDir, name).writeBytes(bytes)
                    bo.addProperty(k, REF + name)
                }
            }
        }
        return o.toString()
    }

    private fun dataUrl(ref: String): String {
        val f = photoFile(ref) ?: return ""
        if (!f.exists()) return ""
        val mime = if (f.name.endsWith(".png")) "image/png" else "image/jpeg"
        return "data:$mime;base64," + Base64.getEncoder().encodeToString(f.readBytes())
    }

    private fun refs(raw: String): List<String> = Regex("\"(rgphoto:[^\"]+)\"").findAll(raw).map { it.groupValues[1] }.toList()

    private fun wrap(sourceId: String?, d: CoreDescription): String = JsonObject().apply {
        sourceId?.toLongOrNull()?.let { addProperty("id", it) } ?: sourceId?.let { addProperty("id", it) }
        addProperty("no", d.core)
        addProperty(EDITED, true)
        add("data", CoreJson.toJsonObject(d))
    }.toString()

    companion object {
        const val REF = "rgphoto:"
        /** Marks a core changed on the phone: a later "Export all wells" import keeps it. */
        const val EDITED = "mobileEdited"
        private val PHOTO_KEYS = listOf("photo", "lame")

        fun isEdited(raw: String?): Boolean = raw != null && raw.contains("\"$EDITED\":true")
    }
}
