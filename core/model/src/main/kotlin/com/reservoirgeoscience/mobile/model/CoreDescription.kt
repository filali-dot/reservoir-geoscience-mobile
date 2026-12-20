package com.reservoirgeoscience.mobile.model

/** One lithology of a bed and its percentage (Windows: {k, p}). */
data class LithPart(val key: String = "", val pct: Int = 0)

/**
 * One bed of a core description, with the field names of the Windows software.
 * Thickness is in cm; beds are listed from the top of the core downwards.
 * [extraJson] keeps the fields the phone does not edit (e.g. thin-section
 * image, facies depth marks), so they go back to Windows unchanged.
 */
data class Bed(
    val t: Double = 50.0,
    val fac: String = "",
    val base: String = "",
    val lith: List<LithPart> = listOf(LithPart("sand", 100), LithPart(), LithPart()),
    val gb: String = "",
    val gt: String = "",
    val col: String = "",
    val hc: String = "",
    val bi: Int = 0,
    val feat: List<String> = emptyList(),
    val note: String = "",
    val env: String = "",
    val form: String = "",
    val evo: String = "grad",
    val age: String = "",
    val unit: String = "",
    val core: String = "",
    val cond: String = "",
    val smp: List<String> = emptyList(),
    val por: String = "",
    val tr: String = "",
    val assoc: String = "",
    val interp: String = "",
    val grp: String = "",
    val sty: String = "",
    /** Bed photo as a data URL (data:image/jpeg;base64,...), as stored by Windows. */
    val photo: String = "",
    val vs: String = "",
    val vsd: String = "",
    val vsn: String = "",
    val extraJson: String? = null,
) {
    /** Main lithology key, or "" when not defined. */
    val mainLith: String get() = lith.firstOrNull()?.key ?: ""

    /** Lithology text as in Windows, e.g. "Sandstone 70 % / Siltstone 30 %". */
    fun lithText(): String {
        val ls = lith.filterIndexed { i, l -> l.key.isNotEmpty() && (i == 0 || l.pct > 0) }
        if (ls.isEmpty()) return "Lithology not defined"
        return ls.joinToString(" / ") { CoreCatalog.lithLabel(it.key).substringBefore(" (") + if (ls.size > 1) " ${it.pct} %" else "" }
    }

    /** Column widths (top, base) in 0–1, as bedW() in Windows. */
    fun widths(): Pair<Double, Double> {
        val d = CoreCatalog.LITH_WIDTH[mainLith] ?: .2
        val g = CoreCatalog.GRAIN_BY_KEY
        val wb = g[gb]?.width ?: g[gt]?.width ?: d
        val wt = g[gt]?.width ?: g[gb]?.width ?: d
        return wt to wb
    }
}

/** Facies table entry of the core (meta.facTable). */
data class FaciesEntry(val label: String, val code: Int, val name: String = "", val color: String = "")

/** A core and its bed-by-bed description. */
data class CoreDescription(
    val well: String = "",
    val core: String = "1",
    /** Depth of the top of the core, m. */
    val top: Double = 0.0,
    val beds: List<Bed> = emptyList(),
    val facTable: List<FaciesEntry> = emptyList(),
    val assocs: List<String> = emptyList(),
    /** Original meta object, kept so Windows settings survive a round trip. */
    val metaJson: String? = null,
) {
    val totalCm: Double get() = beds.sumOf { it.t }
    val base: Double get() = top + totalCm / 100

    /** Top and base depth (m) of each bed. */
    fun intervals(): List<Pair<Double, Double>> {
        var y = 0.0
        return beds.map { b -> val a = top + y / 100; y += b.t; a to top + y / 100 }
    }

    /**
     * Facies table as facSync() in Windows: one entry per facies label used,
     * existing entries kept, new ones numbered from the digits of the label.
     */
    fun faciesTable(): List<FaciesEntry> {
        val t = facTable.toMutableList()
        val seen = beds.map { it.fac.trim() }.filter { it.isNotEmpty() }.distinct()
        for (l in seen) {
            if (t.any { it.label == l }) continue
            val taken = t.map { it.code }.toSet()
            var c = Regex("\\d+").find(l)?.value?.toIntOrNull() ?: 0
            if (c <= 0 || c in taken) { c = 1; while (c in taken) c++ }
            t += FaciesEntry(l, c)
        }
        val colored = t.mapIndexed { i, e -> if (e.color.isEmpty()) e.copy(color = CoreCatalog.FACIES_COLORS[i % CoreCatalog.FACIES_COLORS.size]) else e }
        return seen.mapNotNull { l -> colored.firstOrNull { it.label == l } }
    }
}
