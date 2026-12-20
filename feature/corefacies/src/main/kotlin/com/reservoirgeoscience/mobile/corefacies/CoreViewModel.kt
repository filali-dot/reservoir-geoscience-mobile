package com.reservoirgeoscience.mobile.corefacies

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.reservoirgeoscience.mobile.data.CoreItem
import com.reservoirgeoscience.mobile.data.WellRepository
import com.reservoirgeoscience.mobile.model.Bed
import com.reservoirgeoscience.mobile.model.CoreDescription
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CoreState(
    val loading: Boolean = true,
    val wellName: String = "",
    /** Well tops, drawn on the core log where they fall inside the core. */
    val tops: List<com.reservoirgeoscience.mobile.model.Top> = emptyList(),
    val cores: List<CoreItem> = emptyList(),
    /** Open core, or null when the list of cores is shown. */
    val coreId: Long? = null,
    val core: CoreDescription? = null,
    /** Index of the selected bed, or -1. */
    val selected: Int = -1,
    /** True while the bed form is open. */
    val editing: Boolean = false,
    val message: String? = null,
)

class CoreViewModel(private val repo: WellRepository, private val wellId: Long) : ViewModel() {
    private val _state = MutableStateFlow(CoreState())
    val state: StateFlow<CoreState> = _state
    private val store = repo.cores
    private var saveJob: Job? = null

    init {
        viewModelScope.launch {
            val well = repo.loadWell(wellId, emptyList())
            val name = well?.name ?: ""
            _state.update { it.copy(loading = false, wellName = name, tops = well?.tops ?: emptyList(), cores = store.cores(wellId)) }
        }
    }

    fun open(coreId: Long) {
        viewModelScope.launch {
            val d = store.load(coreId)
            _state.update { it.copy(coreId = coreId, core = d, selected = if (d?.beds?.isNotEmpty() == true) 0 else -1, editing = false) }
        }
    }

    fun closeCore() {
        viewModelScope.launch {
            saveJob?.cancel(); flushNow()
            _state.update { it.copy(coreId = null, core = null, selected = -1, editing = false, cores = store.cores(wellId)) }
        }
    }

    fun create(number: String, top: Double) {
        viewModelScope.launch {
            val id = store.create(wellId, number.ifBlank { "1" }, top)
            _state.update { it.copy(cores = store.cores(wellId)) }
            open(id)
        }
    }

    fun deleteCore(coreId: Long) {
        viewModelScope.launch {
            store.delete(coreId)
            _state.update { it.copy(cores = store.cores(wellId), message = "Core deleted.") }
        }
    }

    fun importCore(text: String) {
        viewModelScope.launch {
            val r = runCatching { store.import(wellId, text) }
            _state.update { it.copy(cores = store.cores(wellId), message = r.fold({ "Core imported." }, { e -> "Import failed: ${e.message}" })) }
            r.getOrNull()?.let { open(it) }
        }
    }

    suspend fun exportText(): String {
        flushNow()
        return store.export(_state.value.coreId ?: error("No core open"))
    }

    /** JSON given to the Windows Core sheet engine (tops and gamma-ray of the well added). */
    suspend fun sheetDocument(): String {
        flushNow()
        val id = _state.value.coreId ?: error("No core open")
        val names = repo.curveHeaders(wellId).map { it.name }
        val gr = listOf("GR", "CGR", "SGR").mapNotNull { n -> names.firstOrNull { it.equals(n, true) } }
        val curves = if (gr.isEmpty()) emptyList() else repo.loadWell(wellId, gr)?.curves ?: emptyList()
        return store.sheetDocument(id, _state.value.tops, curves)
    }

    fun select(i: Int) = _state.update { it.copy(selected = i) }
    fun edit(i: Int) = _state.update { it.copy(selected = i, editing = true) }
    fun closeEditor() = _state.update { it.copy(editing = false) }
    fun consumeMessage() = _state.update { it.copy(message = null) }
    fun say(m: String) = _state.update { it.copy(message = m) }

    // ---- edits (each one is saved automatically) ----

    fun updateCore(f: (CoreDescription) -> CoreDescription) {
        val c = _state.value.core ?: return
        _state.update { it.copy(core = f(c)) }
        scheduleSave()
    }

    fun updateBed(i: Int, f: (Bed) -> Bed) = updateCore { c ->
        if (i !in c.beds.indices) c else c.copy(beds = c.beds.toMutableList().also { it[i] = f(it[i]) })
    }

    /** New bed under bed [i] (or at the base), same lithology, 50 cm. */
    fun addBelow(i: Int) {
        val c = _state.value.core ?: return
        val src = c.beds.getOrNull(i)
        val nb = Bed(t = 50.0, lith = src?.lith ?: Bed().lith, fac = src?.fac ?: "", form = src?.form ?: "", unit = src?.unit ?: "", age = src?.age ?: "")
        val at = if (i in c.beds.indices) i + 1 else c.beds.size
        updateCore { it.copy(beds = it.beds.toMutableList().also { l -> l.add(at, nb) }) }
        _state.update { it.copy(selected = at) }
    }

    /** Splits bed [i] into two halves with the same description (photo kept on the upper half). */
    fun split(i: Int) {
        val b = _state.value.core?.beds?.getOrNull(i) ?: return
        val h = Math.round(b.t / 2 * 10) / 10.0
        if (h <= 0 || b.t - h <= 0) return
        updateCore { c -> c.copy(beds = c.beds.toMutableList().also { l -> l[i] = b.copy(t = h); l.add(i + 1, b.copy(t = b.t - h, photo = "")) }) }
    }

    fun delete(i: Int) {
        val c = _state.value.core ?: return
        if (i !in c.beds.indices || c.beds.size <= 1) return
        updateCore { it.copy(beds = it.beds.toMutableList().also { l -> l.removeAt(i) }) }
        _state.update { it.copy(selected = (i - 1).coerceAtLeast(0), editing = false) }
    }

    fun move(i: Int, by: Int) {
        val c = _state.value.core ?: return
        val j = i + by
        if (i !in c.beds.indices || j !in c.beds.indices) return
        updateCore { it.copy(beds = it.beds.toMutableList().also { l -> val t = l[i]; l[i] = l[j]; l[j] = t }) }
        _state.update { it.copy(selected = j) }
    }

    fun setPhoto(i: Int, jpeg: ByteArray) {
        viewModelScope.launch {
            val old = _state.value.core?.beds?.getOrNull(i)?.photo
            val ref = store.savePhoto(jpeg)
            updateBed(i) { it.copy(photo = ref) }
            old?.let { store.photoFile(it)?.delete() }
        }
    }

    fun removePhoto(i: Int) {
        val old = _state.value.core?.beds?.getOrNull(i)?.photo ?: return
        updateBed(i) { it.copy(photo = "") }
        store.photoFile(old)?.delete()
    }

    fun photoFile(ref: String) = store.photoFile(ref)

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch { delay(400); flushNow() }
    }

    private suspend fun flushNow() {
        val s = _state.value
        val id = s.coreId ?: return
        val c = s.core ?: return
        store.save(id, c)
    }

    override fun onCleared() {
        // The screen is gone: save the last edits outside the cancelled scope.
        if (saveJob?.isActive == true) {
            saveJob?.cancel()
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.NonCancellable).launch { flushNow() }
        }
        super.onCleared()
    }

    companion object {
        fun factory(repo: WellRepository, wellId: Long) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = CoreViewModel(repo, wellId) as T
        }
    }
}
