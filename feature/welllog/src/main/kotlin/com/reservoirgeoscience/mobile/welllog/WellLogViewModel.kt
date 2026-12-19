package com.reservoirgeoscience.mobile.welllog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.reservoirgeoscience.mobile.data.WellRepository
import com.reservoirgeoscience.mobile.model.Track
import com.reservoirgeoscience.mobile.model.TrackCurve
import com.reservoirgeoscience.mobile.model.Well
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class WellLogState(
    val loading: Boolean = true,
    val well: Well? = null,
    val tracks: List<Track> = emptyList(),
    val window: DepthWindow = DepthWindow(0.0, 100.0),
    val fullRange: DepthWindow = DepthWindow(0.0, 100.0),
    val error: String? = null,
)

class WellLogViewModel(private val repo: WellRepository, private val wellId: Long) : ViewModel() {
    private val _state = MutableStateFlow(WellLogState())
    val state: StateFlow<WellLogState> = _state

    init {
        viewModelScope.launch {
            try {
                val headers = repo.curveHeaders(wellId)
                val shell = repo.loadWell(wellId, emptyList())
                val tracks = shell?.tracks?.filter { it.type == "cv" && !it.hidden && it.curves.isNotEmpty() }
                    ?.takeIf { it.isNotEmpty() }
                    ?: defaultTracks(headers.map { it.name })
                val needed = tracks.flatMap { t -> t.curves.map { it.name } }.distinct()
                    .filter { n -> headers.any { it.name == n } }
                val well = repo.loadWell(wellId, needed)
                val top = headers.filter { it.name in needed }.mapNotNull { it.topDepth }.minOrNull() ?: 0.0
                val base = headers.filter { it.name in needed }.mapNotNull { it.baseDepth }.maxOrNull() ?: (top + 100.0)
                val full = DepthWindow(top, if (base > top) base else top + 1.0)
                val first = DepthWindow(top, minOf(full.base, top + 50.0))
                _state.value = WellLogState(false, well, tracks, first, full)
            } catch (e: Exception) {
                _state.value = WellLogState(loading = false, error = e.message ?: e.toString())
            }
        }
    }

    /** Zoom by [factor] (>1 zooms out) around [anchor] depth, staying within the well. */
    fun zoom(factor: Double, anchor: Double) {
        val s = _state.value
        val span = (s.window.span * factor).coerceIn(1.0, s.fullRange.span.coerceAtLeast(1.0))
        val ratio = if (s.window.span > 0) (anchor - s.window.top) / s.window.span else 0.5
        set(anchor - ratio * span, span)
    }

    /** Scroll by [metres] (positive = deeper). */
    fun scroll(metres: Double) {
        val s = _state.value
        set(s.window.top + metres, s.window.span)
    }

    private fun set(top: Double, span: Double) {
        val f = _state.value.fullRange
        val t = top.coerceIn(f.top, (f.base - span).coerceAtLeast(f.top))
        _state.value = _state.value.copy(window = DepthWindow(t, t + span))
    }

    companion object {
        /** Standard tracks when the well has no layout from the Windows software. */
        fun defaultTracks(names: List<String>): List<Track> {
            fun pick(vararg candidates: String) = candidates.firstOrNull { c -> names.any { it.equals(c, true) } }
                ?.let { c -> names.first { it.equals(c, true) } }
            val out = mutableListOf<Track>()
            pick("GR", "SGR", "CGR")?.let { out += Track("gr", "cv", "GAMMA RAY", 150, false, listOf(TrackCurve(it, 0.0, 150.0, false, "#2e8b57"))) }
            val rhob = pick("RHOB", "RHOZ", "DEN")
            val nphi = pick("NPHI", "NEUTRON", "TNPH")
            val dn = listOfNotNull(
                rhob?.let { TrackCurve(it, 1.95, 2.95, false, "#c0392b") },
                nphi?.let { TrackCurve(it, 0.45, -0.15, false, "#2c6fbb") },
            )
            if (dn.isNotEmpty()) out += Track("dn", "cv", "DENSITY / NEUTRON", 150, false, dn)
            pick("DT", "DTC")?.let { out += Track("dt", "cv", "SONIC", 130, false, listOf(TrackCurve(it, 140.0, 40.0, false, "#8e44ad"))) }
            val res = listOfNotNull(pick("RESD", "RT", "ILD", "LLD"), pick("RESM", "ILM", "LLS"), pick("RESS", "MSFL"))
            if (res.isNotEmpty()) out += Track("res", "cv", "RESISTIVITY", 150, false,
                res.mapIndexed { i, n -> TrackCurve(n, 0.2, 2000.0, true, listOf("#000000", "#e67e22", "#16a085")[i]) })
            return out
        }

        fun factory(repo: WellRepository, wellId: Long) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = WellLogViewModel(repo, wellId) as T
        }
    }
}
