package com.reservoirgeoscience.mobile.electrofacies

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.reservoirgeoscience.mobile.compute.ElectrofaciesML
import com.reservoirgeoscience.mobile.compute.ElectrofaciesML.Canon
import com.reservoirgeoscience.mobile.compute.Zone
import com.reservoirgeoscience.mobile.data.WellRepository
import com.reservoirgeoscience.mobile.model.Curve
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Method { KMEANS, SUPERVISED }

/** Where the training facies come from (supervised). */
sealed class LabelSource {
    data object CoreFacies : LabelSource()
    data class DiscreteCurve(val name: String) : LabelSource()
}

data class EfSettings(
    val inputs: List<String> = emptyList(),
    val zone: Int = 0,
    val norm: ElectrofaciesML.Norm = ElectrofaciesML.Norm.ROBUST,
    val method: Method = Method.KMEANS,
    val k: Int = 5,
    val labels: LabelSource = LabelSource.CoreFacies,
    val trees: Int = 100,
)

data class EfState(
    val loading: Boolean = true,
    val wellName: String = "",
    val curveNames: List<String> = emptyList(),
    /** Curves that look like facies codes (few distinct integer values). */
    val discreteCurves: List<String> = emptyList(),
    val coreBeds: Int = 0,
    val zones: List<Zone> = emptyList(),
    val tops: List<com.reservoirgeoscience.mobile.model.Top> = emptyList(),
    val settings: EfSettings = EfSettings(),
    val busy: String? = null,
    val result: ElectrofaciesML.Classification? = null,
    val scan: List<Pair<Int, ElectrofaciesML.Quality>> = emptyList(),
    /** Curves shown beside the class track (inputs, original values). */
    val display: List<Curve> = emptyList(),
    val message: String? = null,
)

class ElectrofaciesViewModel(private val repo: WellRepository, private val wellId: Long) : ViewModel() {
    private val _state = MutableStateFlow(EfState())
    val state: StateFlow<EfState> = _state
    private var cache: Map<String, Curve> = emptyMap()
    private var bedIntervals: List<Triple<Double, Double, String>> = emptyList()

    init {
        viewModelScope.launch {
            val headers = repo.curveHeaders(wellId)
            val names = headers.map { it.name }
            val well = repo.loadWell(wellId, emptyList())
            val lo = headers.mapNotNull { it.topDepth }.minOrNull() ?: 0.0
            val hi = headers.mapNotNull { it.baseDepth }.maxOrNull() ?: lo
            val tops = (well?.tops ?: emptyList()).sortedBy { it.depth }
            val zones = listOf(Zone("Whole well", lo, hi + 1e-6)) +
                tops.mapIndexed { i, t -> Zone(t.name, t.depth, if (i + 1 < tops.size) tops[i + 1].depth else hi + 1e-6) }.filter { it.base > it.top }
            // core facies: one interval per described bed with a facies
            val beds = ArrayList<Triple<Double, Double, String>>()
            for (c in repo.cores.cores(wellId)) {
                val d = repo.cores.load(c.id) ?: continue
                d.intervals().zip(d.beds).forEach { (iv, b) -> if (b.fac.isNotBlank()) beds += Triple(iv.first, iv.second, b.fac.trim()) }
            }
            bedIntervals = beds
            // default inputs: first curve found for each quantity
            val picked = Canon.entries.filter { it != Canon.OTHER }.mapNotNull { cn -> names.firstOrNull { ElectrofaciesML.canonOf(it) == cn } }
            val discrete = withContext(Dispatchers.Default) {
                val cands = names.filter { n -> ElectrofaciesML.canonOf(n) == Canon.OTHER }
                cands.filter { n -> curve(n)?.let { isDiscrete(it) } == true }
            }
            _state.update {
                it.copy(
                    loading = false, wellName = well?.name ?: "", curveNames = names, discreteCurves = discrete, coreBeds = beds.size, zones = zones, tops = tops,
                    settings = it.settings.copy(
                        inputs = picked,
                        labels = if (beds.isEmpty() && discrete.isNotEmpty()) LabelSource.DiscreteCurve(discrete.first()) else LabelSource.CoreFacies,
                    ),
                )
            }
        }
    }

    fun update(s: EfSettings) = _state.update { it.copy(settings = s) }
    fun consumeMessage() = _state.update { it.copy(message = null) }

    private suspend fun dataset(): ElectrofaciesML.Dataset {
        val s = _state.value.settings
        require(s.inputs.isNotEmpty()) { "Choose at least one input curve." }
        val curves = s.inputs.map { curve(it) ?: error("Curve $it not found") }
        val z = _state.value.zones.getOrNull(s.zone)
        return withContext(Dispatchers.Default) {
            ElectrofaciesML.buildDataset(curves, top = if (s.zone == 0) null else z?.top, bottom = if (s.zone == 0) null else z?.base, norm = s.norm)
        }
    }

    fun run() = launchBusy("Computing…") {
        val s = _state.value.settings
        val ds = dataset()
        val res = withContext(Dispatchers.Default) {
            when (s.method) {
                Method.KMEANS -> ElectrofaciesML.unsupervised(ds, s.k)
                Method.SUPERVISED -> {
                    val labels = when (val src = s.labels) {
                        LabelSource.CoreFacies -> ElectrofaciesML.labelsFromBeds(ds, bedIntervals)
                        is LabelSource.DiscreteCurve -> ElectrofaciesML.labelsFromCurve(ds, curve(src.name) ?: error("Curve ${src.name} not found"))
                    }
                    ElectrofaciesML.supervised(ds, labels, nTrees = s.trees).first
                }
            }
        }
        val display = s.inputs.mapNotNull { curve(it) }
        _state.update { it.copy(result = res, display = display) }
    }

    fun scanK() = launchBusy("Testing k = 2 to 8…") {
        val ds = dataset()
        val sc = withContext(Dispatchers.Default) { ElectrofaciesML.scan(ds, 2, 8) }
        _state.update { it.copy(scan = sc) }
    }

    /** Saves the classes as a discrete curve (code = class number), visible in the Well Log Viewer. */
    fun saveCurve(name: String) = launchBusy("Saving…") {
        val r = _state.value.result ?: return@launchBusy
        val ds = r.dataset
        val c = Curve(name, "", ds.depth.copyOf(), DoubleArray(ds.n) { (r.labels[it] + 1).toDouble() })
        repo.saveCurve(wellId, c)
        val legend = r.classes.mapIndexed { i, cl -> "${i + 1} = ${cl.code}" }.joinToString(", ")
        _state.update { it.copy(curveNames = (it.curveNames - name) + name, message = "Curve $name saved ($legend).") }
    }

    private fun launchBusy(label: String, block: suspend () -> Unit) {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = label) }
        viewModelScope.launch {
            val r = runCatching { block() }
            _state.update { it.copy(busy = null, message = r.exceptionOrNull()?.let { e -> e.message ?: "Error" } ?: it.message) }
        }
    }

    private suspend fun curve(name: String): Curve? {
        cache[name]?.let { return it }
        val c = repo.loadWell(wellId, listOf(name))?.curve(name) ?: return null
        cache = cache + (name to c)
        return c
    }

    private fun isDiscrete(c: Curve): Boolean {
        val vals = HashSet<Double>()
        var n = 0
        for (v in c.values) {
            val x = ElectrofaciesML.sentinel(v) ?: continue
            if (x != Math.rint(x)) return false
            vals += x; n++
            if (vals.size > 30) return false
        }
        return n > 10 && vals.size in 2..30
    }

    companion object {
        fun factory(repo: WellRepository, wellId: Long) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ElectrofaciesViewModel(repo, wellId) as T
        }
    }
}
