package com.reservoirgeoscience.mobile.correlation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.reservoirgeoscience.mobile.compute.Correlation
import com.reservoirgeoscience.mobile.data.CurveHeader
import com.reservoirgeoscience.mobile.data.WellRepository
import com.reservoirgeoscience.mobile.model.Curve
import com.reservoirgeoscience.mobile.model.Top
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One well of the project, as offered in the well picker. */
data class CorrWell(val id: Long, val name: String)

/** A well ready to draw: its reference depth (datum), tops and loaded curves. */
data class ShownWell(val id: Long, val name: String, val reference: Double, val tops: List<Top>, val curves: Map<String, Curve>)

data class CorrState(
    val loading: Boolean = true,
    val busy: Boolean = false,
    /** All wells, in display order (left to right). */
    val order: List<CorrWell> = emptyList(),
    val selected: Set<Long> = emptySet(),
    /** Curves present in at least one selected well. */
    val curveNames: List<String> = emptyList(),
    val curves: Set<String> = emptySet(),
    val scales: Map<String, Correlation.Scale> = emptyMap(),
    val topNames: List<Correlation.TopName> = emptyList(),
    val tops: Set<String> = emptySet(),
    /** Null = absolute MD, else the name of the top the wells are flattened on. */
    val datum: String? = null,
    val labels: Boolean = true,
    val connections: Boolean = true,
    /** Display depth range from the last auto-fit (relative to the datum). */
    val from: Double = 0.0,
    val to: Double = 1000.0,
    /** Bumped at each auto-fit so the screen resets its view. */
    val fitId: Int = 0,
    val wells: List<ShownWell> = emptyList(),
    val notes: List<String> = emptyList(),
)

class CorrelationViewModel(private val repo: WellRepository) : ViewModel() {
    private val _state = MutableStateFlow(CorrState())
    val state: StateFlow<CorrState> = _state

    private val headers = HashMap<Long, List<CurveHeader>>()
    private val tops = HashMap<Long, List<Top>>()
    private val curveCache = HashMap<Pair<Long, String>, Curve>()

    init {
        viewModelScope.launch {
            val all = repo.observeWells().first().map { CorrWell(it.id, it.name) }
            val sel = all.take(3).map { it.id }.toSet()
            _state.update { it.copy(loading = false, order = all, selected = sel) }
            refreshSelection(first = true)
        }
    }

    private suspend fun ensureWell(id: Long) {
        if (id !in headers) headers[id] = repo.curveHeaders(id)
        if (id !in tops) tops[id] = repo.loadWell(id, emptyList())?.tops?.sortedBy { it.depth } ?: emptyList()
    }

    private fun selectedInOrder(s: CorrState = _state.value) = s.order.filter { it.id in s.selected }

    /** After a change of wells: new curves and tops get their default on/off state, as in Windows. */
    private suspend fun refreshSelection(first: Boolean = false) {
        _state.update { it.copy(busy = true) }
        val sel = selectedInOrder()
        sel.forEach { ensureWell(it.id) }
        val names = LinkedHashSet<String>()
        sel.forEach { w -> headers[w.id]!!.forEach { names += it.name } }
        val tn = Correlation.topNames(sel.map { tops[it.id]!! })
        _state.update { s ->
            val known = s.curveNames.toSet()
            val curves = s.curves.toMutableSet()
            names.filter { it !in known }.forEach { n -> if (Correlation.isCoded(n) || n.equals("GR", true)) curves += n }
            val oldTops = s.topNames.map { it.name }.toSet()
            val shown = (if (first) emptySet() else s.tops).toMutableSet()
            tn.filter { it.name !in oldTops || first }.forEach { t -> if (t.wells >= 2 && shown.size < 10) shown += t.name }
            val datum = s.datum?.takeIf { d -> tn.any { it.name == d } }
            s.copy(curveNames = names.toList(), curves = curves.filter { it in names }.toSet(), topNames = tn, tops = shown, datum = datum)
        }
        reload(fit = true)
    }

    /** Loads the curves needed, computes default scales and the shown wells. */
    private suspend fun reload(fit: Boolean) {
        _state.update { it.copy(busy = true) }
        val s = _state.value
        val sel = selectedInOrder(s)
        for (w in sel) {
            val have = headers[w.id]!!.map { it.name }.toSet()
            val need = s.curves.filter { it in have && (w.id to it) !in curveCache }
            if (need.isNotEmpty()) repo.loadWell(w.id, need)?.curves?.forEach { curveCache[w.id to it.name] = it }
        }
        val notes = ArrayList<String>()
        val shown = sel.mapNotNull { w ->
            val t = tops[w.id]!!
            val r = Correlation.reference(t, s.datum)
            if (r == null) { notes += "${w.name}: no top \"${s.datum}\", not shown"; return@mapNotNull null }
            ShownWell(w.id, w.name, r, t, s.curves.mapNotNull { n -> curveCache[w.id to n]?.let { n to it } }.toMap())
        }
        val scales = s.scales.toMutableMap()
        s.curves.filter { !Correlation.isCoded(it) && it !in scales }.forEach { n ->
            scales[n] = Correlation.defaultScale(n, scales.size, shown.mapNotNull { it.curves[n] })
        }
        var from = s.from
        var to = s.to
        if (fit) {
            val f = Correlation.autoFit(
                shown.map { w -> Triple(w.reference, w.tops, w.curves.values.firstOrNull()?.depthRange() ?: headers[w.id]?.firstOrNull()?.let { h -> if (h.topDepth != null && h.baseDepth != null) h.topDepth!!..h.baseDepth!! else null }) },
                s.tops,
            )
            from = f.first; to = f.second
        }
        _state.update {
            it.copy(busy = false, wells = shown, notes = notes, scales = scales, from = from, to = to, fitId = if (fit) it.fitId + 1 else it.fitId)
        }
    }

    fun toggleWell(id: Long) {
        _state.update { s -> s.copy(selected = if (id in s.selected) s.selected - id else s.selected + id) }
        viewModelScope.launch { refreshSelection() }
    }

    fun move(id: Long, delta: Int) {
        _state.update { s ->
            val l = s.order.toMutableList()
            val i = l.indexOfFirst { it.id == id }
            val j = i + delta
            if (i < 0 || j !in l.indices) s else { val w = l.removeAt(i); l.add(j, w); s.copy(order = l) }
        }
        viewModelScope.launch { reload(fit = false) }
    }

    fun toggleCurve(name: String) {
        _state.update { s -> s.copy(curves = if (name in s.curves) s.curves - name else s.curves + name) }
        viewModelScope.launch { reload(fit = false) }
    }

    fun setScale(name: String, scale: Correlation.Scale) = _state.update { it.copy(scales = it.scales + (name to scale)) }

    fun toggleTop(name: String) = _state.update { s -> s.copy(tops = if (name in s.tops) s.tops - name else s.tops + name) }
    fun allTops(on: Boolean) = _state.update { s -> s.copy(tops = if (on) s.topNames.map { it.name }.toSet() else emptySet()) }

    fun setDatum(d: String?) {
        _state.update { it.copy(datum = d) }
        viewModelScope.launch { reload(fit = true) }
    }

    fun setLabels(on: Boolean) = _state.update { it.copy(labels = on) }
    fun setConnections(on: Boolean) = _state.update { it.copy(connections = on) }
    fun autoFit() = viewModelScope.launch { reload(fit = true) }

    companion object {
        fun factory(repo: WellRepository) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = CorrelationViewModel(repo) as T
        }
    }
}
