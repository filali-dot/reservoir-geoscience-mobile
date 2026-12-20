package com.reservoirgeoscience.mobile.maps

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.reservoirgeoscience.mobile.compute.Correlation
import com.reservoirgeoscience.mobile.compute.MapGrid
import com.reservoirgeoscience.mobile.data.WellRepository
import com.reservoirgeoscience.mobile.model.Curve
import com.reservoirgeoscience.mobile.model.Top
import com.reservoirgeoscience.mobile.model.WellLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class MapProperty(val label: String, val needsTopB: Boolean = false, val needsCurve: Boolean = false) {
    WELLS("Well map (no property)"),
    TOP_MD("Top depth, MD (m)"),
    TOP_TVDSS("Top depth subsea, MD − KB (m, vertical well)"),
    ISOPACH("Thickness between two tops (m)", needsTopB = true),
    CURVE_MEAN("Mean of a curve between two tops", needsTopB = true, needsCurve = true),
}

data class MapWell(val id: Long, val name: String, val p: MapGrid.P?, val value: Double?, val why: String? = null)

data class MapResult(
    val wells: List<MapWell>,
    val frame: MapGrid.Frame?,
    val grid: MapGrid.Grid?,
    val vmin: Double,
    val vmax: Double,
    val loo: MapGrid.Loo?,
    val mixed: Boolean,
    val logScale: Boolean,
)

data class MapsState(
    val loading: Boolean = true,
    val busy: Boolean = false,
    val property: MapProperty = MapProperty.TOP_MD,
    val topNames: List<Correlation.TopName> = emptyList(),
    val topA: String? = null,
    val topB: String? = null,
    val curveNames: List<String> = emptyList(),
    val curve: String? = null,
    val power: Double = 2.0,
    val result: MapResult? = null,
)

class MapsViewModel(private val repo: WellRepository) : ViewModel() {
    private val _state = MutableStateFlow(MapsState())
    val state: StateFlow<MapsState> = _state

    private class Info(val id: Long, val name: String, val loc: WellLocation?, val tops: List<Top>, val curves: List<String>)
    private var infos: List<Info> = emptyList()
    private val curveCache = HashMap<Pair<Long, String>, Curve?>()

    init {
        viewModelScope.launch {
            infos = repo.observeWells().first().map { s ->
                val w = repo.loadWell(s.id, emptyList())
                Info(s.id, s.name, w?.location, w?.tops ?: emptyList(), repo.curveHeaders(s.id).map { it.name })
            }
            val tn = Correlation.topNames(infos.map { it.tops })
            // defaults: the shallowest top found in the most wells, then the next such top below it
            val maxN = tn.maxOfOrNull { it.wells } ?: 0
            val wide = tn.filter { it.wells * 2 >= maxN }
            val a = wide.firstOrNull()?.name
            val b = wide.getOrNull(1)?.name ?: tn.firstOrNull { it.name != a }?.name
            val curves = infos.flatMap { it.curves }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
            _state.update {
                it.copy(loading = false, topNames = tn, topA = a, topB = b, curveNames = curves, curve = curves.firstOrNull { c -> c.equals("GR", true) } ?: curves.firstOrNull())
            }
            recompute()
        }
    }

    fun setProperty(p: MapProperty) { _state.update { it.copy(property = p) }; recompute() }
    fun setTopA(t: String) { _state.update { it.copy(topA = t) }; recompute() }
    fun setTopB(t: String) { _state.update { it.copy(topB = t) }; recompute() }
    fun setCurve(c: String) { _state.update { it.copy(curve = c) }; recompute() }
    fun setPower(p: Double) { _state.update { it.copy(power = p.coerceIn(1.0, 4.0)) }; recompute() }

    private fun recompute() = viewModelScope.launch {
        _state.update { it.copy(busy = true) }
        val s = _state.value
        val coords = MapGrid.coords(infos.map { it.loc })
        val logScale = s.property == MapProperty.CURVE_MEAN && s.curve?.let { Correlation.isResistivity(it) } == true
        val wells = infos.mapIndexed { i, w ->
            val p = coords.points[i]
            val (v, why) = valueOf(w, s)
            MapWell(w.id, w.name, p, v, why)
        }
        val res = withContext(Dispatchers.Default) {
            val placed = wells.mapNotNull { it.p }
            val frame = if (placed.isEmpty()) null else MapGrid.frame(placed)
            val pts = wells.filter { it.p != null && it.value != null && it.value.isFinite() && (!logScale || it.value > 0) }
                .map { MapGrid.V(it.p!!.x, it.p.y, if (logScale) kotlin.math.log10(it.value!!) else it.value!!) }
            val grid = if (frame != null && s.property != MapProperty.WELLS) MapGrid.grid(pts, frame, 50, s.power) else null
            val vs = pts.map { it.v }
            MapResult(
                wells, frame, grid,
                vs.minOrNull() ?: 0.0, vs.maxOrNull() ?: 1.0,
                if (s.property == MapProperty.WELLS) null else MapGrid.leaveOneOut(pts, s.power),
                coords.mixed, logScale,
            )
        }
        _state.update { it.copy(busy = false, result = res) }
    }

    private suspend fun valueOf(w: Info, s: MapsState): Pair<Double?, String?> {
        fun top(n: String?) = w.tops.firstOrNull { it.name == n }?.depth
        return when (s.property) {
            MapProperty.WELLS -> null to null
            MapProperty.TOP_MD -> top(s.topA)?.let { it to null } ?: (null to "no top ${s.topA}")
            MapProperty.TOP_TVDSS -> {
                val d = top(s.topA) ?: return null to "no top ${s.topA}"
                val kb = w.loc?.kb ?: return null to "no KB"
                (d - kb) to null
            }
            MapProperty.ISOPACH -> {
                val a = top(s.topA) ?: return null to "no top ${s.topA}"
                val b = top(s.topB) ?: return null to "no top ${s.topB}"
                kotlin.math.abs(b - a) to null
            }
            MapProperty.CURVE_MEAN -> {
                val a = top(s.topA) ?: return null to "no top ${s.topA}"
                val b = top(s.topB) ?: return null to "no top ${s.topB}"
                val name = s.curve ?: return null to "no curve chosen"
                if (name !in w.curves) return null to "no curve $name"
                val c = curveCache.getOrPut(w.id to name) { repo.loadWell(w.id, listOf(name))?.curves?.firstOrNull() } ?: return null to "no curve $name"
                val lo = minOf(a, b); val hi = maxOf(a, b)
                var sum = 0.0; var n = 0
                for (i in 0 until c.size) { val v = c.values[i]; if (c.depths[i] in lo..hi && !v.isNaN()) { sum += v; n++ } }
                if (n == 0) null to "no $name values in the interval" else (sum / n) to null
            }
        }
    }

    companion object {
        fun factory(repo: WellRepository) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = MapsViewModel(repo) as T
        }
    }
}
