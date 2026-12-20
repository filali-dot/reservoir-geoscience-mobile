package com.reservoirgeoscience.mobile.io

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.reservoirgeoscience.mobile.model.Bed
import com.reservoirgeoscience.mobile.model.CoreDescription
import com.reservoirgeoscience.mobile.model.FaciesEntry
import com.reservoirgeoscience.mobile.model.LithPart

/**
 * Core description JSON of the Windows software.
 *
 * Reads either a core of "Export all wells" ({id, no, data: {v, meta, beds}})
 * or the file of the "JSON" button ({v, meta, beds}). Writes the "JSON"
 * button format, which the Windows Import button reads back.
 */
object CoreJson {
    private val EDITED = setOf(
        "t", "fac", "base", "lith", "gb", "gt", "col", "hc", "bi", "feat", "note", "env", "form", "evo", "age", "unit",
        "core", "cond", "smp", "por", "tr", "assoc", "interp", "grp", "sty", "photo", "vs", "vsd", "vsn",
    )

    fun read(text: String): CoreDescription {
        val root = JsonParser.parseString(text)
        require(root.isJsonObject) { "Not a core description (JSON object expected)." }
        var o = root.asJsonObject
        val no = o.str("no")
        o.obj("data")?.let { o = it }
        require(o.has("beds") || o.has("meta")) { "Not a core description: no \"meta\" or \"beds\"." }
        val meta = o.obj("meta") ?: JsonObject()
        val beds = o.arr("beds")?.mapNotNull { it.takeIf { e -> e.isJsonObject }?.asJsonObject?.let(::bed) } ?: emptyList()
        return CoreDescription(
            well = meta.str("well") ?: "",
            core = meta.str("core")?.takeIf { it.isNotEmpty() } ?: no ?: "1",
            top = meta.num("top") ?: 0.0,
            beds = beds,
            facTable = meta.arr("facTable")?.mapNotNull { e ->
                val f = e.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                FaciesEntry(f.str("label") ?: return@mapNotNull null, f.num("code")?.toInt() ?: 0, f.str("name") ?: "", f.str("color") ?: "")
            } ?: emptyList(),
            assocs = meta.arr("assocs")?.mapNotNull { it.takeIf { e -> e.isJsonPrimitive }?.asString } ?: emptyList(),
            metaJson = meta.toString(),
        )
    }

    private fun bed(o: JsonObject): Bed {
        val extra = JsonObject().also { x -> o.entrySet().filter { it.key !in EDITED }.forEach { x.add(it.key, it.value) } }
        val lith = MutableList(3) { LithPart() }
        val la = o.arr("lith")
        if (la != null) {
            for (i in 0 until minOf(3, la.size())) {
                val l = la[i].takeIf { it.isJsonObject }?.asJsonObject ?: continue
                lith[i] = LithPart(l.str("k") ?: "", l.num("p")?.toInt() ?: 0)
            }
        } else lith[0] = LithPart("sand", 100)
        val t = o.num("t")
        return Bed(
            t = if (t != null && t > 0) t else 50.0,
            fac = o.str("fac") ?: "", base = o.str("base") ?: "", lith = lith,
            gb = o.str("gb") ?: "", gt = o.str("gt") ?: "", col = o.str("col") ?: "", hc = o.str("hc") ?: "",
            bi = o.num("bi")?.toInt() ?: 0,
            feat = o.arr("feat")?.mapNotNull { it.takeIf { e -> e.isJsonPrimitive }?.asString } ?: emptyList(),
            note = o.str("note") ?: "", env = o.str("env") ?: "", form = o.str("form") ?: "",
            evo = if (o.str("evo") == "abr") "abr" else "grad",
            age = o.str("age") ?: "", unit = o.str("unit") ?: "", core = o.str("core") ?: "", cond = o.str("cond") ?: "",
            smp = o.arr("smp")?.mapNotNull { it.takeIf { e -> e.isJsonPrimitive }?.asString } ?: emptyList(),
            por = o.str("por") ?: "", tr = o.str("tr") ?: "", assoc = o.str("assoc") ?: "", interp = o.str("interp") ?: "",
            grp = o.str("grp") ?: "", sty = o.str("sty") ?: "",
            photo = o.str("photo")?.takeIf { it.startsWith("data:image/") || it.startsWith("rgphoto:") } ?: "",
            vs = o.str("vs") ?: "", vsd = o.str("vsd") ?: "", vsn = o.str("vsn") ?: "",
            extraJson = if (extra.size() > 0) extra.toString() else null,
        )
    }

    /** The {v, meta, beds} object written by the Windows "JSON" button. */
    fun toJsonObject(c: CoreDescription): JsonObject {
        val meta = c.metaJson?.let { runCatching { JsonParser.parseString(it).asJsonObject }.getOrNull() } ?: JsonObject()
        meta.addProperty("well", c.well)
        meta.addProperty("core", c.core)
        meta.addProperty("top", c.top)
        meta.add("facTable", JsonArray().apply {
            c.faciesTable().forEach { f ->
                add(JsonObject().apply { addProperty("label", f.label); addProperty("code", f.code); addProperty("name", f.name); addProperty("color", f.color) })
            }
        })
        if (c.assocs.isNotEmpty()) meta.add("assocs", JsonArray().apply { c.assocs.forEach { add(it) } })
        return JsonObject().apply {
            addProperty("v", 1)
            add("meta", meta)
            add("beds", JsonArray().apply { c.beds.forEach { add(bedJson(it)) } })
        }
    }

    fun write(c: CoreDescription, pretty: Boolean = false): String {
        val g = GsonBuilder().disableHtmlEscaping().apply { if (pretty) setPrettyPrinting() }.create()
        return g.toJson(toJsonObject(c))
    }

    private fun bedJson(b: Bed): JsonObject {
        val o = JsonObject()
        o.addProperty("t", if (b.t == Math.rint(b.t)) b.t.toLong() as Number else b.t)
        o.addProperty("fac", b.fac); o.addProperty("base", b.base)
        o.add("lith", JsonArray().apply { b.lith.forEach { add(JsonObject().apply { addProperty("k", it.key); addProperty("p", it.pct) }) } })
        o.addProperty("gb", b.gb); o.addProperty("gt", b.gt); o.addProperty("col", b.col); o.addProperty("hc", b.hc)
        o.addProperty("bi", b.bi)
        o.add("feat", JsonArray().apply { b.feat.forEach { add(it) } })
        o.addProperty("note", b.note); o.addProperty("env", b.env); o.addProperty("form", b.form); o.addProperty("evo", b.evo)
        o.addProperty("age", b.age); o.addProperty("unit", b.unit); o.addProperty("core", b.core); o.addProperty("cond", b.cond)
        o.add("smp", JsonArray().apply { b.smp.forEach { add(it) } })
        o.addProperty("por", b.por); o.addProperty("tr", b.tr); o.addProperty("assoc", b.assoc); o.addProperty("interp", b.interp)
        o.addProperty("grp", b.grp); o.addProperty("sty", b.sty); o.addProperty("photo", b.photo)
        o.addProperty("vs", b.vs); o.addProperty("vsd", b.vsd); o.addProperty("vsn", b.vsn)
        b.extraJson?.let { ex -> runCatching { JsonParser.parseString(ex).asJsonObject }.getOrNull()?.entrySet()?.forEach { if (!o.has(it.key)) o.add(it.key, it.value) } }
        return o
    }

    private fun JsonObject.obj(k: String): JsonObject? = get(k)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun JsonObject.arr(k: String): JsonArray? = get(k)?.takeIf { it.isJsonArray }?.asJsonArray
    private fun JsonObject.str(k: String): String? = get(k)?.takeIf { it.isJsonPrimitive }?.asString
    private fun JsonObject.num(k: String): Double? = get(k)?.let { e: JsonElement ->
        if (e.isJsonPrimitive) (e as JsonPrimitive).let { p -> if (p.isNumber) p.asDouble else p.asString.trim().replace(',', '.').toDoubleOrNull() } else null
    }
}
