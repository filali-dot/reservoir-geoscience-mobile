package com.reservoirgeoscience.mobile.crossplot

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.reservoirgeoscience.mobile.compute.Crossplot
import com.reservoirgeoscience.mobile.compute.CrossplotPreset
import com.reservoirgeoscience.mobile.compute.CurveAliases
import com.reservoirgeoscience.mobile.compute.Regression
import com.reservoirgeoscience.mobile.compute.XPoint
import com.reservoirgeoscience.mobile.compute.Zone
import com.reservoirgeoscience.mobile.data.WellRepository
import com.reservoirgeoscience.mobile.model.Curve
import com.reservoirgeoscience.mobile.model.Top
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How points are coloured: one colour, by a third curve, or by the zone between tops. */
enum class ColorMode { NONE, CURVE, ZONE }

data class CrossplotSettings(
    val x: String = "",
    val y: String = "",
    val logX: Boolean = false,
    val logY: Boolean = false,
    val colorMode: ColorMode = ColorMode.ZONE,
    val colorCurve: String = "",
    /** Index in [CrossplotState.zones]; 0 = whole well. */
    val zone: Int = 0,
)

data class CrossplotState(
    val loading: Boolean = true,
    val wellName: String = "",
    val curveNames: List<String> = emptyList(),
    val tops: List<Top> = emptyList(),
    val zones: List<Zone> = emptyList(),
    val settings: CrossplotSettings = CrossplotSettings(),
    val points: List<XPoint> = emptyList(),
    /** Zone index of each point when colouring by zone (-1 = above the first top). */
    val pointZones: IntArray = IntArray(0),
    val regression: Regression = Regression(0, notAvailable = "n < 5"),
    val busy: Boolean = false,
)

class CrossplotViewModel(private val repo: WellRepository, private val wellId: Long) : ViewModel() {
    private val _state = MutableStateFlow(CrossplotState())
    val state: StateFlow<CrossplotState> = _state
    private var cache: Map<String, Curve> = emptyMap()

    init {
        viewModelScope.launch {
            val headers = repo.curveHeaders(wellId)
            val names = headers.map { it.name }
            val well = repo.loadWell(wellId, emptyList())
            val tops = well?.tops ?: emptyList()
            val lo = headers.mapNotNull { it.topDepth }.minOrNull() ?: 0.0
            val hi = headers.mapNotNull { it.baseDepth }.maxOrNull() ?: lo
            val zones = listOf(Zone("Whole well", lo, hi + 1e-6)) + zonesFromTops(tops, hi)
            _state.update { it.copy(loading = false, wellName = well?.name ?: "", curveNames = names, tops = tops, zones = zones) }
            applyPreset(CrossplotPreset.GR_DT)
        }
    }

    fun applyPreset(p: CrossplotPreset) {
        val names = _state.value.curveNames
        val x = CurveAliases.names(names, p.x) ?: ""
        val y = CurveAliases.names(names, p.y) ?: ""
        val z = CurveAliases.names(names, CurveAliases.RT + CurveAliases.RT_EXTRA) ?: ""
        update(_state.value.settings.copy(x = x, y = y, colorCurve = _state.value.settings.colorCurve.ifEmpty { z }))
    }

    fun update(s: CrossplotSettings) {
        _state.update { it.copy(settings = s, busy = true) }
        viewModelScope.launch {
            val st = _state.value
            val xc = curve(s.x)
            val yc = curve(s.y)
            val zc = if (s.colorMode == ColorMode.CURVE) curve(s.colorCurve) else null
            val zone = st.zones.getOrNull(s.zone)
            val (pts, reg, pz) = withContext(Dispatchers.Default) {
                if (xc == null || yc == null) Triple(emptyList(), Regression(0, notAvailable = "n < 5"), IntArray(0))
                else {
                    val pts = Crossplot.pair(xc, yc, zc, zone?.top, zone?.base)
                    val zs = st.zones.drop(1)
                    val pz = IntArray(pts.size) { i -> zs.indexOfFirst { pts[i].depth >= it.top && pts[i].depth < it.base } }
                    Triple(pts, Crossplot.regression(pts, s.logX, s.logY), pz)
                }
            }
            _state.update { it.copy(points = pts, regression = reg, pointZones = pz, busy = false) }
        }
    }

    private fun zonesFromTops(tops: List<Top>, base: Double): List<Zone> {
        val s = tops.sortedBy { it.depth }
        return s.mapIndexed { i, t -> Zone(t.name, t.depth, if (i + 1 < s.size) s[i + 1].depth else base + 1e-6) }
            .filter { it.base > it.top }
    }

    private suspend fun curve(name: String): Curve? {
        if (name.isEmpty()) return null
        cache[name]?.let { return it }
        val c = repo.loadWell(wellId, listOf(name))?.curve(name) ?: return null
        cache = cache + (name to c)
        return c
    }

    companion object {
        fun factory(repo: WellRepository, wellId: Long) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = CrossplotViewModel(repo, wellId) as T
        }
    }
}

