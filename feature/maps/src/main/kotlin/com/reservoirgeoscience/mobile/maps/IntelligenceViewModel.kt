package com.reservoirgeoscience.mobile.maps

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.reservoirgeoscience.mobile.compute.Intelligence
import com.reservoirgeoscience.mobile.compute.MapGrid
import com.reservoirgeoscience.mobile.data.WellRepository
import com.reservoirgeoscience.mobile.model.CoreDescription
import com.reservoirgeoscience.mobile.model.WellLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class GiTab(val label: String) { READY("1 · Data readiness"), PROPS("2 · Reservoir properties"), MAP("3 · Indicative map") }

enum class GiProp(val label: String) {
    PHI("PHIE mean of plugs (%)"),
    K("K geometric mean of plugs (mD, interpolated in log10)"),
    N("Number of plug points"),
    FAC("Facies (proportions per well)"),
    LITH("Lithology (proportions per well)"),
    ;
    val categorical get() = this == FAC || this == LITH
}

/** Pie of one well: (colour, fraction) in key order. */
class Pie(val parts: List<Pair<Int, Double>>)

data class GiState(
    val loading: Boolean = true,
    val progress: String = "",
    val tab: GiTab = GiTab.READY,
    val wells: List<Intelligence.WellSum> = emptyList(),
    val prop: GiProp = GiProp.PHI,
    val power: Double = 2.0,
    val map: MapResult? = null,
    val pies: Map<Long, Pie> = emptyMap(),
    val keys: List<Pair<String, Int>> = emptyList(),
)

/**
 * Geoscience Intelligence (lot A of Windows): reads every well of the
 * project, then shows readiness, plug statistics and an indicative map.
 * Nothing is written into the project.
 */
class IntelligenceViewModel(private val repo: WellRepository) : ViewModel() {
    private val _state = MutableStateFlow(GiState())
    val state: StateFlow<GiState> = _state
    private var ids: List<Long> = emptyList()
    private var locs: List<WellLocation?> = emptyList()

    init {
        viewModelScope.launch {
            val list = repo.observeWells().first()
            val out = ArrayList<Intelligence.WellSum>()
            val ls = ArrayList<WellLocation?>()
            list.forEachIndexed { i, s ->
                _state.update { it.copy(progress = "Reading well ${i + 1} / ${list.size}: ${s.name}") }
                val names = repo.curveHeaders(s.id).map { it.name }
                val w = repo.loadWell(s.id, names)
                val cores = repo.cores.cores(s.id).mapNotNull { repo.cores.load(it.id) }
                val loc = w?.location
                ls += loc
                val input = Intelligence.WellIn(
                    s.name, loc?.x, loc?.y, loc?.latitude, loc?.longitude, loc?.kb, null,
                    w?.curves?.map { Intelligence.CurveIn(it.name, it.unit, it.depths, it.values) } ?: emptyList(),
                    cores.map { coreIn(it) },
                )
                out += withContext(Dispatchers.Default) { Intelligence.summarize(input) }
            }
            ids = list.map { it.id }
            locs = ls
            _state.update { it.copy(loading = false, wells = out) }
            recompute()
        }
    }

    fun setTab(t: GiTab) = _state.update { it.copy(tab = t) }
    fun setProp(p: GiProp) { _state.update { it.copy(prop = p) }; recompute() }
    fun setPower(p: Double) { _state.update { it.copy(power = p.coerceIn(1.0, 4.0)) }; recompute() }
    fun csv(): String = Intelligence.csv(_state.value.wells)

    private fun recompute() = viewModelScope.launch {
        val s = _state.value
        val coords = MapGrid.coords(locs)
        if (s.prop.categorical) {
            val fac = s.prop == GiProp.FAC
            val keys = Intelligence.catKeys(s.wells, fac)
            val col = keys.mapIndexed { i, k -> k to PAL[i % PAL.size] }.toMap()
            val pies = HashMap<Long, Pie>()
            val wells = s.wells.mapIndexed { i, w ->
                val tot = if (fac) w.facT else w.lithT
                val m = if (fac) w.fac else w.lith
                val has = tot > 0 && !w.ex
                if (has) pies[ids[i]] = Pie(m.keys.sorted().map { k -> col.getValue(k) to m.getValue(k) / tot })
                MapWell(ids[i], w.name, coords.points[i], if (has) tot else null, if (w.ex) "example well, excluded" else "none")
            }
            val placed = wells.filter { it.p != null && it.value != null }.map { it.p!! }
            val frame = if (placed.isEmpty()) null else MapGrid.frame(placed)
            _state.update { it.copy(map = MapResult(wells, frame, null, 0.0, 1.0, null, coords.mixed, false), pies = pies, keys = keys.map { k -> k to col.getValue(k) }) }
            return@launch
        }
        val log = s.prop == GiProp.K
        val wells = s.wells.mapIndexed { i, w ->
            val v = if (w.ex) null else when (s.prop) { GiProp.PHI -> w.phi; GiProp.K -> w.k; else -> w.n.toDouble() }
            val ok = v != null && v.isFinite() && (!log || v > 0)
            MapWell(ids[i], w.name, coords.points[i], if (ok) v else null, if (w.ex) "example well, excluded" else "no value")
        }
        val res = withContext(Dispatchers.Default) {
            val pts = wells.filter { it.p != null && it.value != null }.map { MapGrid.V(it.p!!.x, it.p.y, if (log) kotlin.math.log10(it.value!!) else it.value!!) }
            val frame = if (pts.isEmpty()) null else MapGrid.frame(pts.map { MapGrid.P(it.x, it.y) })
            val grid = if (frame != null) MapGrid.grid(pts, frame, 50, s.power) else null
            val vs = pts.map { it.v }
            MapResult(wells, frame, grid, vs.minOrNull() ?: 0.0, vs.maxOrNull() ?: 1.0, MapGrid.leaveOneOut(pts, s.power), coords.mixed, log)
        }
        _state.update { it.copy(map = res, pies = emptyMap(), keys = emptyList()) }
    }

    companion object {
        val PAL = intArrayOf(0xFFE41A1C.toInt(), 0xFF377EB8.toInt(), 0xFF4DAF4A.toInt(), 0xFF984EA3.toInt(), 0xFFFF7F00.toInt(), 0xFFA65628.toInt(), 0xFFF781BF.toInt(), 0xFF999999.toInt(), 0xFF17BECF.toInt(), 0xFFBCBD22.toInt(), 0xFF8C564B.toInt(), 0xFF2CA02C.toInt())

        private fun num(e: JsonElement?): Double? {
            if (e == null || e.isJsonNull) return null
            val s = runCatching { e.asString }.getOrNull() ?: return null
            // parseFloat: leading number of the text
            val m = Regex("^\\s*[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?").find(s) ?: return null
            return m.value.trim().toDoubleOrNull()?.takeIf { it.isFinite() }
        }

        /** Plugs (meta.plog), imported core-analysis table (meta.xtab) and beds of one core, as Windows reads them. */
        fun coreIn(c: CoreDescription): Intelligence.CoreIn {
            val plugs = ArrayList<Intelligence.Plug>()
            val tab = ArrayList<Intelligence.TabRow>()
            val meta: JsonObject? = c.metaJson?.let { runCatching { JsonParser.parseString(it).asJsonObject }.getOrNull() }
            meta?.get("plog")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { p ->
                if (!p.isJsonObject) return@forEach
                val o = p.asJsonObject
                plugs += Intelligence.Plug(num(o.get("d")) ?: Double.NaN, num(o.get("phi")), num(o.get("k")))
            }
            val x = meta?.get("xtab")?.takeIf { it.isJsonObject }?.asJsonObject
            val cols = x?.get("cols")?.takeIf { it.isJsonArray }?.asJsonArray
            val rows = x?.get("rows")?.takeIf { it.isJsonArray }?.asJsonArray
            if (cols != null && rows != null) {
                var jp = -1; var jk = -1
                val names = cols.map { q -> runCatching { q.asJsonObject.get("n").asString }.getOrDefault("") }
                val units = cols.map { q -> runCatching { q.asJsonObject.get("u").asString }.getOrDefault("") }
                names.forEachIndexed { j, n ->
                    if (jp < 0 && Regex("phi|poro", RegexOption.IGNORE_CASE).containsMatchIn(n) && !Regex("log|neu|nphi|dphi", RegexOption.IGNORE_CASE).containsMatchIn(n)) jp = j
                    if (jk < 0 && Regex("^k(_|$|\\b)|perm", RegexOption.IGNORE_CASE).containsMatchIn(n)) jk = j
                }
                rows.forEach { r ->
                    if (!r.isJsonArray) return@forEach
                    val a = r.asJsonArray
                    fun at(i: Int) = if (i in 0 until a.size()) num(a[i]) else null
                    val d = at(0) ?: return@forEach
                    tab += Intelligence.TabRow(d, if (jp >= 0) at(7 + jp) else null, if (jp >= 0) units[jp] else "", if (jk >= 0) at(7 + jk) else null)
                }
            }
            val beds = c.beds.map { b -> Intelligence.BedIn(b.t, b.fac, b.lith.map { it.key to it.pct }) }
            return Intelligence.CoreIn(plugs, tab, beds)
        }

        fun factory(repo: WellRepository) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = IntelligenceViewModel(repo) as T
        }
    }
}
