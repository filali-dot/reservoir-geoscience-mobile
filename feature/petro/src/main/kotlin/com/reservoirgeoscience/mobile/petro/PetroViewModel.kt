package com.reservoirgeoscience.mobile.petro

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.reservoirgeoscience.mobile.compute.CurveAliases
import com.reservoirgeoscience.mobile.compute.PetroParameters
import com.reservoirgeoscience.mobile.compute.PetroResult
import com.reservoirgeoscience.mobile.compute.PetroSummary
import com.reservoirgeoscience.mobile.compute.Petrophysics
import com.reservoirgeoscience.mobile.compute.ZoneSummary
import com.reservoirgeoscience.mobile.data.WellRepository
import com.reservoirgeoscience.mobile.model.Curve
import com.reservoirgeoscience.mobile.model.Top
import com.reservoirgeoscience.mobile.welllog.DepthWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Input curve names chosen for the interpretation ("" = none). */
data class PetroInputs(val gr: String = "", val rhob: String = "", val nphi: String = "", val rt: String = "")

/** Results turned into curves for the viewer, plus the zone table. */
data class PetroOutput(
    val result: PetroResult,
    val curves: Map<String, Curve>,
    val summaries: List<ZoneSummary>,
    val fullRange: DepthWindow,
)

data class PetroState(
    val loading: Boolean = true,
    val wellName: String = "",
    val curveNames: List<String> = emptyList(),
    val tops: List<Top> = emptyList(),
    val inputs: PetroInputs = PetroInputs(),
    val params: PetroParameters = PetroParameters(),
    val computing: Boolean = false,
    val output: PetroOutput? = null,
    val window: DepthWindow = DepthWindow(0.0, 100.0),
    val message: String? = null,
)

class PetroViewModel(private val repo: WellRepository, private val wellId: Long) : ViewModel() {
    private val _state = MutableStateFlow(PetroState())
    val state: StateFlow<PetroState> = _state
    private var loaded: Map<String, Curve> = emptyMap()

    init {
        viewModelScope.launch {
            val names = repo.curveHeaders(wellId).map { it.name }
            val well = repo.loadWell(wellId, emptyList())
            fun pick(windows: List<String>, extra: List<String>) =
                CurveAliases.names(names, windows) ?: CurveAliases.names(names, extra) ?: ""
            _state.update {
                it.copy(
                    loading = false,
                    wellName = well?.name ?: "",
                    curveNames = names,
                    tops = well?.tops ?: emptyList(),
                    inputs = PetroInputs(
                        gr = pick(CurveAliases.GR, CurveAliases.GR_EXTRA),
                        rhob = pick(CurveAliases.RHOB, CurveAliases.RHOB_EXTRA),
                        nphi = pick(CurveAliases.NPHI, CurveAliases.NPHI_EXTRA),
                        rt = pick(CurveAliases.RT, CurveAliases.RT_EXTRA),
                    ),
                )
            }
        }
    }

    fun setInputs(inputs: PetroInputs) = _state.update { it.copy(inputs = inputs) }
    fun setParams(params: PetroParameters) = _state.update { it.copy(params = params) }

    /** Sets GR clean / shale to P5 / P95 of the selected gamma ray, as the Windows button does. */
    fun autoGr() {
        viewModelScope.launch {
            val gr = curve(_state.value.inputs.gr)
            val p = gr?.let { PetroSummary.grCleanShale(it) }
            if (p == null) _state.update { it.copy(message = "Select a gamma-ray curve with enough values first.") }
            else _state.update { it.copy(params = it.params.copy(grClean = p.first, grShale = p.second), message = null) }
        }
    }

    fun compute() {
        val s = _state.value
        _state.update { it.copy(computing = true, message = null) }
        viewModelScope.launch {
            try {
                val gr = curve(s.inputs.gr)
                val rhob = curve(s.inputs.rhob)
                val nphi = curve(s.inputs.nphi)
                val rt = curve(s.inputs.rt)
                val out = withContext(Dispatchers.Default) {
                    val r = Petrophysics.compute(s.params, gr, rhob, nphi, rt)
                    if (r.depths.size < 3) null else {
                        val d = r.depths
                        val curves = linkedMapOf(
                            "VSH" to Curve("VSH", "v/v", d, r.vsh),
                            "PHIT" to Curve("PHIT", "v/v", d, r.phit),
                            "PHIE" to Curve("PHIE", "v/v", d, r.phie),
                            "SW" to Curve("SW", "v/v", d, r.sw),
                            "K" to Curve("K", "mD", d, r.permeability),
                        )
                        gr?.let { curves["GR"] = it }
                        val zones = PetroSummary.zones(r, s.tops)
                        PetroOutput(r, curves, zones.map { PetroSummary.summarize(r, it) }, DepthWindow(d.first(), d.last()))
                    }
                }
                if (out == null) {
                    _state.update { it.copy(computing = false, output = null, message = "Fewer than 3 samples: choose at least one input curve.") }
                } else {
                    val f = out.fullRange
                    _state.update {
                        it.copy(computing = false, output = out, window = DepthWindow(f.top, minOf(f.base, f.top + 50.0)))
                    }
                }
            } catch (e: Exception) {
                _state.update { it.copy(computing = false, message = "Computation failed: ${e.message ?: e}") }
            }
        }
    }

    fun zoom(factor: Double, anchor: Double) {
        val s = _state.value
        val f = s.output?.fullRange ?: return
        val span = (s.window.span * factor).coerceIn(1.0, (f.base - f.top).coerceAtLeast(1.0))
        val ratio = if (s.window.span > 0) (anchor - s.window.top) / s.window.span else 0.5
        setWindow(anchor - ratio * span, span)
    }

    fun scroll(metres: Double) = setWindow(_state.value.window.top + metres, _state.value.window.span)

    private fun setWindow(top: Double, span: Double) {
        val f = _state.value.output?.fullRange ?: return
        val t = top.coerceIn(f.top, (f.base - span).coerceAtLeast(f.top))
        _state.update { it.copy(window = DepthWindow(t, t + span)) }
    }

    private suspend fun curve(name: String): Curve? {
        if (name.isEmpty()) return null
        loaded[name]?.let { return it }
        val c = repo.loadWell(wellId, listOf(name))?.curve(name)
        if (c != null) loaded = loaded + (name to c)
        return c
    }

    companion object {
        fun factory(repo: WellRepository, wellId: Long) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = PetroViewModel(repo, wellId) as T
        }
    }
}
