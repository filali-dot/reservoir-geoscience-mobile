package com.reservoirgeoscience.mobile.crossplot

import com.reservoirgeoscience.mobile.compute.CrossplotLibrary.Pole
import com.reservoirgeoscience.mobile.compute.CrossplotLibrary.Settings
import org.json.JSONArray
import org.json.JSONObject

/** Saves the crossplot library entries as JSON in the project settings. */
internal object LibraryJson {
    fun encode(s: Settings): String = JSONObject().apply {
        put("v", 1)
        put("e01On", s.e01On); put("dtma", s.dtma); put("dtf", s.dtf); put("rhoma", s.rhoma); put("rhof", s.rhof)
        put("wyllie", s.wyllie); put("rhg", s.rhg)
        put("d01On", s.d01On); put("d01RhoF", s.d01RhoF); put("d01PeF", s.d01PeF); put("d01Rows", rows(s.d01Rows))
        put("ndOn", s.ndOn); put("ndPercent", s.ndPercent); put("ndRhoF", s.ndRhoF); put("ndNF", s.ndNF); put("ndRows", rows(s.ndRows))
    }.toString()

    fun decode(text: String): Settings? = runCatching {
        val o = JSONObject(text)
        val d = Settings()
        Settings(
            e01On = o.optBoolean("e01On", d.e01On), dtma = o.optString("dtma"), dtf = o.optString("dtf"),
            rhoma = o.optString("rhoma"), rhof = o.optString("rhof"),
            wyllie = o.optBoolean("wyllie", d.wyllie), rhg = o.optBoolean("rhg", d.rhg),
            d01On = o.optBoolean("d01On"), d01RhoF = o.optString("d01RhoF"), d01PeF = o.optString("d01PeF"),
            d01Rows = poles(o.optJSONArray("d01Rows")),
            ndOn = o.optBoolean("ndOn"), ndPercent = o.optBoolean("ndPercent"), ndRhoF = o.optString("ndRhoF"),
            ndNF = o.optString("ndNF"), ndRows = poles(o.optJSONArray("ndRows")),
        )
    }.getOrNull()

    private fun rows(p: List<Pole>) = JSONArray().apply {
        p.forEach { put(JSONObject().put("label", it.label).put("rho", it.rho).put("value", it.value)) }
    }

    private fun poles(a: JSONArray?): List<Pole> = List(3) { i ->
        a?.optJSONObject(i)?.let { Pole(it.optString("label"), it.optString("rho"), it.optString("value")) } ?: Pole()
    }
}
