package com.reservoirgeoscience.mobile.electrofacies

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.reservoirgeoscience.mobile.compute.BayesDiscriminant
import com.reservoirgeoscience.mobile.compute.Clustering
import com.reservoirgeoscience.mobile.compute.DensityModes
import com.reservoirgeoscience.mobile.compute.ElectrofaciesML
import com.reservoirgeoscience.mobile.compute.ElectrofaciesML.Canon
import com.reservoirgeoscience.mobile.compute.ElectrofaciesML.Classification
import com.reservoirgeoscience.mobile.compute.Supervised
import com.reservoirgeoscience.mobile.compute.Zone
import com.reservoirgeoscience.mobile.data.WellRepository
import com.reservoirgeoscience.mobile.model.Curve
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The two Windows tabs: "3. Unsupervised Learning" and "4. Supervised Learning". */
enum class Tab { UNSUP, SUP }

/** Sub-tabs of Unsupervised Learning, as in Windows. */
enum class Sub(val label: String) { CLUSTER("Clustering (K-Means, GMM…)"), DENSITY("Density & modes (EasyTrace)"), LINKED("Linked view") }

/** Where the training facies come from (supervised). */
sealed class LabelSource {
    data object CoreFacies : LabelSource()
    data class DiscreteCurve(val name: String) : LabelSource()
}

/** Results that the Linked view can show. */
enum class Source(val label: String) { CLUSTER("Clustering"), DENSITY("Density classes"), BAYES("Bayes assignment"), SUP("Supervised") }

enum class ColorMode(val label: String) { CLASSES("Classes"), MINE("My colours"), NONE("Grey") }

data class EfSettings(
    val inputs: List<String> = emptyList(),
    val zone: Int = 0,
    val norm: ElectrofaciesML.Norm = ElectrofaciesML.Norm.ROBUST,
    val tab: Tab = Tab.UNSUP,
    val sub: Sub = Sub.CLUSTER,
    // clustering
    val algo: Clustering.Algo = Clustering.Algo.KMEANS,
    val k: Int = 5,
    val kmin: Int = 2,
    val kmax: Int = 8,
    val seed: Int = 42,
    val nInit: Int = 10,
    val fullCov: Boolean = false,
    val fuzz: Double = 2.0,
    val wardCap: Int = 2000,
    // density & modes
    val kern: DensityModes.Kernel = DensityModes.Kernel.EPAN,
    val h: String = "",
    val h2: String = "",
    val cap: Int = 2000,
    val dSeed: Int = 42,
    val minPct: Double = 1.0,
    val peakMin: Double = 0.25,
    val tau: Double = 0.5,
    val dx1: Int = 0, val dy1: Int = 1, val dx2: Int = 0, val dy2: Int = 2,
    // Bayes
    val bMethod: BayesDiscriminant.Method = BayesDiscriminant.Method.LINEAR,
    val bProp: Boolean = false,
    val bH: String = "",
    val bCap: Int = 1500,
    val bFolds: Int = 10,
    val tauLow: Double = 0.5,
    // supervised
    val labels: LabelSource = LabelSource.CoreFacies,
    val minN: Int = 30,
    val use: Map<String, Boolean> = emptyMap(),
    val group: Map<String, String> = emptyMap(),
    val sup: Supervised.Params = Supervised.Params(),
    // linked view
    val source: Source = Source.CLUSTER,
    val colorMode: ColorMode = ColorMode.CLASSES,
    val brush: Int = 1,
    val lx1: Int = 0, val ly1: Int = 1, val lx2: Int = 0, val ly2: Int = 2, val lh: Int = 0,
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
    val cluster: Classification? = null,
    val scan: List<Pair<Int, ElectrofaciesML.Quality>> = emptyList(),
    val estimate: DensityModes.Estimate? = null,
    val selected: Set<Int> = emptySet(),
    val peakNames: Map<Int, String> = emptyMap(),
    val kde: Classification? = null,
    val validation: BayesDiscriminant.Validation? = null,
    val bayes: Classification? = null,
    val labelCounts: List<Pair<String, Int>> = emptyList(),
    val supervised: Classification? = null,
    val diag: Supervised.Diag? = null,
    /** Linked view: selected samples and the colours given with the palette (0 = none). */
    val selection: BooleanArray? = null,
    val mine: IntArray? = null,
    val linkVersion: Int = 0,
    /** Curves shown beside the class track (inputs, original values). */
    val display: List<Curve> = emptyList(),
    val message: String? = null,
) {
    fun result(s: Source): Classification? = when (s) { Source.CLUSTER -> cluster; Source.DENSITY -> kde; Source.BAYES -> bayes; Source.SUP -> supervised }
}

class ElectrofaciesViewModel(private val repo: WellRepository, private val wellId: Long) : ViewModel() {
    private val _state = MutableStateFlow(EfState())
    val state: StateFlow<EfState> = _state
    private var cache: Map<String, Curve> = emptyMap()
    private var bedIntervals: List<Triple<Double, Double, String>> = emptyList()
    private var densDs: ElectrofaciesML.Dataset? = null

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
            refreshLabelCounts()
        }
    }

    fun update(s: EfSettings) {
        val old = _state.value.settings
        _state.update { it.copy(settings = s) }
        if (old.labels != s.labels || old.inputs != s.inputs || old.zone != s.zone || old.minN != s.minN) refreshLabelCounts()
        if (old.inputs != s.inputs || old.zone != s.zone || old.norm != s.norm) {
            // the density estimate belongs to the previous data set
            densDs = null
            _state.update { it.copy(estimate = null, selected = emptySet(), kde = null, bayes = null, validation = null) }
        }
    }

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

    private suspend fun display() = _state.value.settings.inputs.mapNotNull { curve(it) }

    // ------------------------------------------------------------ clustering

    fun runCluster() = launchBusy("Computing…") {
        val s = _state.value.settings
        val ds = dataset()
        require(ds.p >= 2) { "Choose at least 2 input curves." }
        val res = withContext(Dispatchers.Default) { Clustering.run(ds, s.algo, s.k, s.seed, s.nInit, s.fullCov, s.fuzz, s.wardCap) }
        _state.update { it.copy(cluster = res, display = display()).withSource(Source.CLUSTER) }
    }

    fun scanK() = launchBusy("Exploring k…") {
        val s = _state.value.settings
        val ds = dataset()
        require(s.kmin in 2..15 && s.kmax in s.kmin..15) { "k: between 2 and 15, kmin ≤ kmax." }
        val sc = withContext(Dispatchers.Default) {
            (s.kmin..minOf(s.kmax, ds.n - 1)).map { k ->
                _state.update { it.copy(busy = "Exploring k = $k…") }
                k to Clustering.run(ds, s.algo, k, s.seed, minOf(s.nInit, 5), s.fullCov, s.fuzz, s.wardCap).quality!!
            }
        }
        _state.update { it.copy(scan = sc) }
    }

    // ------------------------------------------------------------ density & modes

    fun suggestH() = launchBusy("…") {
        val s = _state.value.settings
        val ds = dataset()
        val hs = DensityModes.hSuggest(minOf(ds.n, s.cap), ds.p, s.kern)
        val t = "%.3f".format(java.util.Locale.US, hs)
        _state.update { it.copy(settings = it.settings.copy(h = t, h2 = t), message = "Suggested h = $t. Smaller h = more, narrower peaks; larger h or h₂ = fewer, broader peaks.") }
    }

    fun estimate() = launchBusy("Density…") {
        val s0 = _state.value.settings
        val ds = dataset()
        require(ds.p >= 2) { "Choose at least 2 input curves." }
        require(ds.n >= 50) { "Too few samples (${ds.n})." }
        val cap = s0.cap.coerceIn(200, 4000)
        val m = minOf(ds.n, cap)
        val hs = DensityModes.hSuggest(m, ds.p, s0.kern)
        val hv = s0.h.toDoubleOrNull() ?: hs
        val h2 = s0.h2.toDoubleOrNull() ?: hv
        require(hv > 0 && h2 > 0) { "h and h₂ must be positive." }
        val e = withContext(Dispatchers.Default) { DensityModes.estimate(ds, hv, h2, s0.kern, cap, s0.dSeed) { p -> _state.update { it.copy(busy = p) } } }
        densDs = ds
        val f = { v: Double -> "%.3f".format(java.util.Locale.US, v) }
        _state.update {
            it.copy(
                estimate = e, selected = DensityModes.preselect(e, s0.minPct, s0.peakMin), peakNames = emptyMap(), kde = null, bayes = null, validation = null,
                settings = it.settings.copy(cap = cap, h = it.settings.h.ifBlank { f(hv) }, h2 = it.settings.h2.ifBlank { f(h2) }),
                message = "${e.modes.size} peak(s) found." + if (e.dropped > 0) " (${e.dropped} minor peak(s) ignored)" else "",
            )
        }
    }

    fun togglePeak(id: Int) = _state.update { it.copy(selected = if (id in it.selected) it.selected - id else it.selected + id) }
    fun namePeak(id: Int, name: String) = _state.update { it.copy(peakNames = it.peakNames + (id to name)) }

    fun createClasses() = launchBusy("Typical samples…") {
        val st = _state.value
        val e = st.estimate ?: return@launchBusy
        val ds = densDs ?: error("Estimate the density again.")
        val chosen = e.modes.filter { it.id in st.selected }
        require(chosen.size >= 2) { "Select at least 2 peaks." }
        val res = withContext(Dispatchers.Default) {
            DensityModes.buildClasses(ds, e, chosen, st.settings.tau, chosen.map { st.peakNames[it.id] }) { p -> _state.update { it.copy(busy = p) } }
        }
        _state.update { it.copy(kde = res, bayes = null, validation = null, display = display()).withSource(Source.DENSITY) }
    }

    private fun bayesOptions(src: Classification): BayesDiscriminant.Options {
        val s = _state.value.settings
        var h = s.bH.toDoubleOrNull() ?: 0.0
        if (s.bMethod == BayesDiscriminant.Method.NONPAR && h <= 0) {
            val nTrain = src.typical?.count { it } ?: 0
            h = DensityModes.hSuggest(minOf(nTrain, s.bCap * src.classes.size), src.dataset.p, DensityModes.Kernel.GAUSS)
            _state.update { it.copy(settings = it.settings.copy(bH = "%.3f".format(java.util.Locale.US, h))) }
        }
        return BayesDiscriminant.Options(s.bMethod, s.bProp, if (h > 0) h else 0.4, maxOf(100, s.bCap), 42)
    }

    fun validateBayes() = launchBusy("Validating…") {
        val src = _state.value.kde ?: error("Create the classes from the density peaks first.")
        val o = bayesOptions(src)
        val s = _state.value.settings
        val v = withContext(Dispatchers.Default) {
            val ds = src.dataset; val typ = src.typical!!
            val rows = (0 until ds.n).filter { typ[it] }
            require(rows.size >= 20) { "Training sample too small (${rows.size})." }
            BayesDiscriminant.validate(DensityModes.zp(ds).z, src.labels, rows, ds.p, src.classes.size, o, s.bFolds) { p -> _state.update { it.copy(busy = p) } }
        }
        _state.update { it.copy(validation = v) }
    }

    fun assignBayes() = launchBusy("Assigning the samples…") {
        val src = _state.value.kde ?: error("Create the classes from the density peaks first.")
        val o = bayesOptions(src)
        val res = withContext(Dispatchers.Default) { BayesDiscriminant.assign(src, o, _state.value.settings.tauLow) { p -> _state.update { it.copy(busy = p) } } }
        _state.update { it.copy(bayes = res).withSource(Source.BAYES) }
    }

    // ------------------------------------------------------------ supervised

    private suspend fun rawLabels(ds: ElectrofaciesML.Dataset): Array<String?> = when (val src = _state.value.settings.labels) {
        LabelSource.CoreFacies -> ElectrofaciesML.labelsFromBeds(ds, bedIntervals)
        is LabelSource.DiscreteCurve -> ElectrofaciesML.labelsFromCurve(ds, curve(src.name) ?: error("Curve ${src.name} not found"))
    }

    private fun refreshLabelCounts() {
        viewModelScope.launch {
            val counts = runCatching { Supervised.labelCounts(rawLabels(dataset())) }.getOrDefault(emptyList())
            _state.update { st ->
                val s = st.settings
                val use = counts.associate { (n, c) -> n to (s.use[n] ?: (c >= s.minN)) }
                st.copy(labelCounts = counts, settings = s.copy(use = use))
            }
        }
    }

    fun train() = launchBusy("Training…") {
        val s = _state.value.settings
        val ds = dataset()
        val labels = Supervised.applyGroups(rawLabels(ds), s.use, s.group)
        val (res, diag) = withContext(Dispatchers.Default) { Supervised.run(ds, labels, s.sup) }
        _state.update { it.copy(supervised = res, diag = diag, display = display()).withSource(Source.SUP) }
    }

    // ------------------------------------------------------------ linked view

    private fun EfState.withSource(src: Source): EfState {
        val r = result(src) ?: return this
        return copy(settings = settings.copy(source = src), selection = BooleanArray(r.dataset.n), mine = IntArray(r.dataset.n), linkVersion = linkVersion + 1)
    }

    fun setSource(src: Source) = _state.update { it.withSource(src) }

    /** Selects the samples for which [pick] is true (replaces the selection). */
    fun select(pick: (Int) -> Boolean) = _state.update { st ->
        val r = st.result(st.settings.source) ?: return@update st
        val sel = BooleanArray(r.dataset.n) { pick(it) }
        st.copy(selection = sel, linkVersion = st.linkVersion + 1)
    }

    fun clearSelection() = select { false }

    fun paint() = _state.update { st ->
        val sel = st.selection ?: return@update st
        val mine = (st.mine ?: IntArray(sel.size)).copyOf()
        for (i in sel.indices) if (sel[i]) mine[i] = st.settings.brush
        st.copy(mine = mine, settings = st.settings.copy(colorMode = ColorMode.MINE), linkVersion = st.linkVersion + 1)
    }

    fun clearMine() = _state.update { st -> st.copy(mine = st.mine?.let { IntArray(it.size) }, linkVersion = st.linkVersion + 1) }

    // ------------------------------------------------------------ save

    /** Saves the classes as a discrete curve (code = class number), visible in the Well Log Viewer. */
    fun saveCurve(r: Classification, name: String) = launchBusy("Saving…") {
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
