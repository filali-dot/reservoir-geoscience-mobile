package com.reservoirgeoscience.mobile.electrofacies

import android.graphics.Paint
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reservoirgeoscience.mobile.compute.BayesDiscriminant
import com.reservoirgeoscience.mobile.compute.Clustering
import com.reservoirgeoscience.mobile.compute.Crossplot
import com.reservoirgeoscience.mobile.compute.DensityModes
import com.reservoirgeoscience.mobile.compute.ElectrofaciesML
import com.reservoirgeoscience.mobile.compute.ElectrofaciesML.Classification
import com.reservoirgeoscience.mobile.compute.Supervised
import com.reservoirgeoscience.mobile.welllog.drawTops
import com.reservoirgeoscience.mobile.welllog.parseColor
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Palette of the Linked view (as LKP in Windows). */
private val BRUSH = listOf("#e6194b", "#ffe119", "#3cb44b", "#4363d8", "#911eb4", "#f58231", "#46f0f0", "#808080")

/**
 * Electrofacies, organised like the Windows ML module: "Unsupervised
 * Learning" (Clustering, Density & modes EasyTrace-style, Linked view) and
 * "Supervised Learning".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ElectrofaciesScreen(vm: ElectrofaciesViewModel, modifier: Modifier = Modifier) {
    val state by vm.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    LaunchedEffect(state.message) { state.message?.let { Toast.makeText(ctx, it, Toast.LENGTH_LONG).show(); vm.consumeMessage() } }
    if (state.loading) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val s = state.settings
    var saveOf by remember { mutableStateOf<Classification?>(null) }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Input curves", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            state.curveNames.filter { it !in state.discreteCurves }.forEach { n ->
                val on = n in s.inputs
                FilterChip(on, { vm.update(s.copy(inputs = if (on) s.inputs - n else s.inputs + n)) }, { Text(n) })
            }
        }
        Hint("Resistivities are used in log10. Missing values (-999.25) and out-of-range values are removed, as in Windows. 3 to 7 discriminant logs are advised.")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Picker("Interval", s.zone, state.zones.indices.toList(), { state.zones.getOrNull(it)?.name ?: "" }) { vm.update(s.copy(zone = it)) }
            Picker("Normalisation", s.norm, ElectrofaciesML.Norm.entries, { mapOf(ElectrofaciesML.Norm.ROBUST to "robust (median, IQR)", ElectrofaciesML.Norm.Z to "z-score", ElectrofaciesML.Norm.NONE to "none")[it]!! }) {
                vm.update(s.copy(norm = it))
            }
        }
        HorizontalDivider()
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(s.tab == Tab.UNSUP, { vm.update(s.copy(tab = Tab.UNSUP)) }, { Text("3. Unsupervised Learning") })
            FilterChip(s.tab == Tab.SUP, { vm.update(s.copy(tab = Tab.SUP)) }, { Text("4. Supervised Learning") })
        }
        if (s.tab == Tab.UNSUP) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Sub.entries.forEach { sb -> FilterChip(s.sub == sb, { vm.update(s.copy(sub = sb)) }, { Text(sb.label) }) }
            }
            when (s.sub) {
                Sub.CLUSTER -> ClusterPanel(state, vm) { saveOf = it }
                Sub.DENSITY -> DensityPanel(state, vm) { saveOf = it }
                Sub.LINKED -> LinkedPanel(state, vm)
            }
        } else SupervisedPanel(state, vm) { saveOf = it }
        state.busy?.let { b ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { CircularProgressIndicator(Modifier.size(22.dp)); Text(b) }
        }
    }
    saveOf?.let { r ->
        var name by remember(r) { mutableStateOf(r.tag) }
        AlertDialog(
            onDismissRequest = { saveOf = null },
            title = { Text("Save as curve") },
            text = {
                Column {
                    OutlinedTextField(name, { name = it.uppercase().filter { c -> c.isLetterOrDigit() || c == '_' } }, label = { Text("Curve name") }, singleLine = true)
                    Hint("Class 1 = first class of the table, 2 = second… The curve appears in the Well Log Viewer.")
                }
            },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { saveOf = null; vm.saveCurve(r, name) }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { saveOf = null }) { Text("Cancel") } },
        )
    }
}

// =============================================================== Clustering

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClusterPanel(state: EfState, vm: ElectrofaciesViewModel, onSave: (Classification) -> Unit) {
    val s = state.settings
    Warn("Unsupervised learning: the classes (UC1, UC2…) are statistical groupings of the logs, without using the core facies. They are not validated facies; their quality is measured by internal indices (silhouette…).")
    Picker("Algorithm", s.algo, Clustering.Algo.entries, { it.label }) { vm.update(s.copy(algo = it)) }
    Text("Number of classes k = ${s.k}")
    Slider(s.k.toFloat(), { vm.update(s.copy(k = it.roundToInt())) }, valueRange = 2f..15f, steps = 12)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        NumField("Seed", s.seed.toString(), 90) { v -> v.toIntOrNull()?.let { vm.update(s.copy(seed = it)) } }
        NumField("Initialisations", s.nInit.toString(), 110) { v -> v.toIntOrNull()?.let { vm.update(s.copy(nInit = it.coerceIn(1, 50))) } }
        when (s.algo) {
            Clustering.Algo.GMM -> Picker("Covariance", s.fullCov, listOf(false, true), { if (it) "full" else "diagonal (robust)" }) { vm.update(s.copy(fullCov = it)) }
            Clustering.Algo.FCM -> NumField("Fuzziness m", s.fuzz.toString(), 100) { v -> v.toDoubleOrNull()?.let { if (it > 1) vm.update(s.copy(fuzz = it)) } }
            Clustering.Algo.WARD -> NumField("Max tree points", s.wardCap.toString(), 120) { v -> v.toIntOrNull()?.let { vm.update(s.copy(wardCap = it.coerceIn(100, 3000))) } }
            else -> {}
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        NumField("k from", s.kmin.toString(), 80) { v -> v.toIntOrNull()?.let { vm.update(s.copy(kmin = it)) } }
        NumField("to", s.kmax.toString(), 70) { v -> v.toIntOrNull()?.let { vm.update(s.copy(kmax = it)) } }
        OutlinedButton(enabled = state.busy == null, onClick = { vm.scanK() }) { Text("Explore the number of classes") }
    }
    if (state.scan.isNotEmpty()) ScanTable(state.scan)
    Button(enabled = state.busy == null && s.inputs.size >= 2, onClick = { vm.runCluster() }) { Text("Run the clustering") }
    Hint("Same seed + same data + same parameters = same classes (reproducible).")
    state.cluster?.let { ResultBlock(it, state, onSave) }
}

@Composable
private fun ScanTable(scan: List<Pair<Int, ElectrofaciesML.Quality>>) {
    val best = scan.maxByOrNull { it.second.silhouette ?: -1.0 }?.first
    Column {
        Text("k   silhouette (high = better)   Davies–Bouldin (low = better)   Calinski–Harabasz", style = MaterialTheme.typography.labelSmall)
        scan.forEach { (k, q) ->
            Text(
                "$k   ${q.silhouette?.let { "%.3f".format(it) } ?: "–"}   ${q.db?.let { "%.3f".format(it) } ?: "–"}   ${q.ch?.let { "%.0f".format(it) } ?: "–"}" + if (k == best) "   ← best silhouette" else "",
                style = MaterialTheme.typography.bodySmall, fontWeight = if (k == best) FontWeight.Bold else FontWeight.Normal,
            )
        }
    }
}

// =============================================================== Density & modes

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DensityPanel(state: EfState, vm: ElectrofaciesViewModel, onSave: (Classification) -> Unit) {
    val s = state.settings
    Warn("Density & modes (EasyTrace approach): each sample is a point in the log space and an electrofacies is a cloud of high-density points. The kernel density is estimated, its peaks (modes) are mapped, and you choose which peaks become classes. The classes are statistical groupings, without the core facies.")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Picker("Kernel", s.kern, DensityModes.Kernel.entries, { it.label }) { vm.update(s.copy(kern = it)) }
        NumField("Smoothing h", s.h, 110, hint = "auto") { vm.update(s.copy(h = it)) }
        OutlinedButton(enabled = state.busy == null, onClick = { vm.suggestH() }) { Text("Suggest") }
        NumField("Mode mapping h₂", s.h2, 130, hint = "= h") { vm.update(s.copy(h2 = it)) }
        NumField("Samples used", s.cap.toString(), 110) { v -> v.toIntOrNull()?.let { vm.update(s.copy(cap = it)) } }
        NumField("Seed", s.dSeed.toString(), 80) { v -> v.toIntOrNull()?.let { vm.update(s.copy(dSeed = it)) } }
        NumField("Ignore peaks < % samples", s.minPct.toString(), 170) { v -> v.toDoubleOrNull()?.let { vm.update(s.copy(minPct = it)) } }
        NumField("Pre-select peaks ≥ × max", s.peakMin.toString(), 170) { v -> v.toDoubleOrNull()?.let { vm.update(s.copy(peakMin = it)) } }
        NumField("Typical ≥ τ × peak", s.tau.toString(), 140) { v -> v.toDoubleOrNull()?.let { if (it in 0.0..1.0) vm.update(s.copy(tau = it)) } }
    }
    Button(enabled = state.busy == null && s.inputs.size >= 2, onClick = { vm.estimate() }) { Text("Estimate the density and map the peaks") }
    Hint("Start with the suggested h and look at the result. Smaller h = more and narrower peaks; larger h or h₂ = fewer, broader peaks. The computation runs on a sample of the data (reproducible with the same seed).")
    val e = state.estimate ?: return
    val chosen = e.modes.filter { it.id in state.selected }
    val colorOf = chosen.withIndex().associate { (r, md) -> md.id to ElectrofaciesML.PALETTE[r % ElectrofaciesML.PALETTE.size] }
    HorizontalDivider()
    Text(
        "Density estimated — kernel ${e.kern.label} · h = %.3f · h₂ = %.3f · ${e.m} samples of ${e.n} · ${e.modes.size} peak(s)".format(e.h, e.h2) +
            if (e.dropped > 0) " (+ ${e.dropped} minor peak(s) ignored)" else "",
        fontWeight = FontWeight.Bold,
    )
    Hint("Tap a bump (or tick it in the table) to use it as a class.")
    Profile(e, chosen.map { it.id }, colorOf, s.tau, Modifier.fillMaxWidth().height(220.dp)) { vm.togglePeak(it) }
    PeakTable(e, state, colorOf, vm)
    Text("Crossplots of the samples (typical samples of the selected peaks in colour, others in grey)", style = MaterialTheme.typography.titleSmall)
    val keys = e.keys
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Picker("X", s.dx1.coerceAtMost(keys.size - 1), keys.indices.toList(), { keys[it] }) { vm.update(s.copy(dx1 = it)) }
        Picker("Y", s.dy1.coerceAtMost(keys.size - 1), keys.indices.toList(), { keys[it] }) { vm.update(s.copy(dy1 = it)) }
    }
    DensScatter(e, chosen, colorOf, s.tau, s.dx1.coerceAtMost(keys.size - 1), s.dy1.coerceAtMost(keys.size - 1), Modifier.fillMaxWidth().aspectRatio(1.2f))
    if (keys.size > 2) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Picker("X", s.dx2.coerceAtMost(keys.size - 1), keys.indices.toList(), { keys[it] }) { vm.update(s.copy(dx2 = it)) }
            Picker("Y", s.dy2.coerceAtMost(keys.size - 1), keys.indices.toList(), { keys[it] }) { vm.update(s.copy(dy2 = it)) }
        }
        DensScatter(e, chosen, colorOf, s.tau, s.dx2.coerceAtMost(keys.size - 1), s.dy2.coerceAtMost(keys.size - 1), Modifier.fillMaxWidth().aspectRatio(1.2f))
    }
    Button(enabled = state.busy == null && chosen.size >= 2, onClick = { vm.createClasses() }) { Text("Create the classes from the ${chosen.size} selected peak(s)") }
    Hint("The typical samples define each class; every other sample is provisionally attached to the nearest selected peak. The classes are statistical, not validated facies; no well is modified.")
    state.kde?.let { kde ->
        ResultBlock(kde, state, onSave)
        BayesBox(kde, state, vm, onSave)
    }
}

@Composable
private fun Profile(e: DensityModes.Estimate, chosen: List<Int>, colorOf: Map<Int, String>, tau: Double, modifier: Modifier, onTap: (Int) -> Unit) {
    val axis = MaterialTheme.colorScheme.onSurfaceVariant
    val tot = e.modes.sumOf { it.mem.size }.coerceAtLeast(1)
    val l = 70f; val t = 16f; val b = 40f
    Canvas(
        modifier.pointerInput(e, chosen) {
            detectTapGestures { pos ->
                val pw = size.width - l - 10f
                var x = 0
                for (md in e.modes) {
                    val x0 = l + x * pw / tot; val x1 = l + (x + md.mem.size) * pw / tot
                    if (pos.x in (x0 - 4f)..(x1 + 4f)) { onTap(md.id); break }
                    x += md.mem.size
                }
            }
        },
    ) {
        val c = drawContext.canvas.nativeCanvas
        val pw = size.width - l - 10f; val ph = size.height - t - b
        val txt = Paint().apply { isAntiAlias = true; textSize = 22f; color = axis.toArgb() }
        val bold = Paint(txt).apply { isFakeBoldText = true; color = android.graphics.Color.BLACK; textAlign = Paint.Align.CENTER }
        val stroke = Paint().apply { isAntiAlias = true; style = Paint.Style.STROKE; strokeWidth = 1.5f; color = android.graphics.Color.DKGRAY }
        val fill = Paint().apply { isAntiAlias = true; style = Paint.Style.FILL }
        val dash = Paint(stroke).apply { pathEffect = android.graphics.DashPathEffect(floatArrayOf(6f, 6f), 0f) }
        fun yy(v: Double) = t + ph - (v / e.mx * ph).toFloat()
        c.drawRect(l, t, l + pw, t + ph, stroke)
        for (g in 0..4) { val v = g / 4.0; c.drawText("%.2f".format(v), 4f, yy(v * e.mx) + 8f, txt) }
        val sc = pw / tot
        var x = 0
        for (md in e.modes) {
            val srt = md.mem.sortedByDescending { e.dS[it] }
            val arr = ArrayDeque<Int>()
            srt.forEachIndexed { k, sx -> if (k == 0) arr.addLast(sx) else if (k % 2 == 1) arr.addLast(sx) else arr.addFirst(sx) }
            val x0 = l + x * sc
            val sel = md.id in chosen
            val path = android.graphics.Path().apply {
                moveTo(x0, yy(0.0))
                arr.forEachIndexed { k, sx -> lineTo(x0 + (k + 0.5f) * sc, yy(e.dS[sx].toDouble())) }
                lineTo(x0 + arr.size * sc, yy(0.0)); close()
            }
            fill.color = parseColor(colorOf[md.id] ?: "#c8c8c8", Color.LightGray).toArgb(); fill.alpha = if (sel) 217 else 140
            c.drawPath(path, fill); c.drawPath(path, stroke)
            val th = yy(tau * md.peak)
            c.drawLine(x0, th, x0 + arr.size * sc, th, dash)
            val lab = if (sel) "UC${chosen.indexOf(md.id) + 1}" else "P${md.id + 1}"
            if (arr.size * sc > 18f || sel) c.drawText(lab, x0 + arr.size * sc / 2, yy(md.peak.toDouble()) - 6f, bold)
            x += md.mem.size
        }
        c.drawText("samples grouped by peak (ordered along PC1); dashed = typical-sample threshold", l, size.height - 8f, txt)
    }
}

@Composable
private fun PeakTable(e: DensityModes.Estimate, state: EfState, colorOf: Map<Int, String>, vm: ElectrofaciesViewModel) {
    val chosen = e.modes.filter { it.id in state.selected }.map { it.id }
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Cell("Use", 50); Cell("Peak", 50); Cell("Class", 60); Cell("Label (optional)", 140); Cell("Peak dens.", 75); Cell("Samples", 65); Cell("%", 50); Cell("Typical", 60)
            e.keys.forEach { Cell("$it P50 [P25–P75]", 150) }
        }
        e.modes.forEach { md ->
            val sel = md.id in state.selected
            val typ = DensityModes.trainMem(md, e, state.settings.tau).size
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(50.dp)) { Checkbox(sel, { vm.togglePeak(md.id) }) }
                Cell("P${md.id + 1}", 50)
                Row(Modifier.width(60.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (sel) { Box(Modifier.size(11.dp).background(parseColor(colorOf[md.id]!!, Color.Gray))); Text(" UC${chosen.indexOf(md.id) + 1}", style = MaterialTheme.typography.bodySmall) } else Text("–")
                }
                Box(Modifier.width(140.dp).padding(2.dp)) {
                    if (sel) SmallField(state.peakNames[md.id] ?: "") { vm.namePeak(md.id, it) } else Text("")
                }
                Cell("%.2f".format(md.pk), 75); Cell("${md.mem.size}", 65); Cell("%.1f".format(md.mem.size * 100.0 / e.m), 50); Cell("$typ", 60)
                for (j in e.keys.indices) {
                    val v = md.mem.map { e.raw[it * e.p + j].toDouble() }.toDoubleArray()
                    val st = ElectrofaciesML.stats(v)
                    val lg = e.keys[j].let { ElectrofaciesML.canonOf(it) == ElectrofaciesML.Canon.RES }
                    val f = { x: Double? -> if (x == null) Double.NaN else if (lg) 10.0.pow(x) else x }
                    Cell("${fmt(f(st?.med))} [${fmt(f(st?.q1))}–${fmt(f(st?.q3))}]", 150)
                }
            }
        }
    }
    Hint("Values: median [Q1–Q3] of the peak samples, original units. “Typical” = samples above τ × peak density: they form the training sample.")
}

@Composable
private fun DensScatter(e: DensityModes.Estimate, chosen: List<DensityModes.Mode>, colorOf: Map<Int, String>, tau: Double, jx: Int, jy: Int, modifier: Modifier) {
    val col = arrayOfNulls<String>(e.m)
    chosen.forEach { md -> DensityModes.trainMem(md, e, tau).forEach { col[it] = colorOf[md.id] } }
    val xs = DoubleArray(e.m) { e.raw[it * e.p + jx].toDouble() }
    val ys = DoubleArray(e.m) { e.raw[it * e.p + jy].toDouble() }
    ScatterCanvas(xs, ys, label(e.keys[jx]), label(e.keys[jy]), modifier, rangeX = mm(xs), rangeY = mm(ys)) { i -> col[i]?.let { parseColor(it, Color.Gray).toArgb() } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BayesBox(src: Classification, state: EfState, vm: ElectrofaciesViewModel, onSave: (Classification) -> Unit) {
    val s = state.settings
    val p = src.dataset.p
    val typ = src.typical ?: return
    val per = IntArray(src.classes.size).also { a -> for (i in typ.indices) if (typ[i]) a[src.labels[i]]++ }
    HorizontalDivider()
    Text("Assign all samples: Bayes discriminant analysis", style = MaterialTheme.typography.titleSmall)
    Hint("The training sample is made of the typical samples of the picked peaks. A rule is built from it and every sample receives a class and a good assignment probability (low values = atypical samples).")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Picker("Method", s.bMethod, BayesDiscriminant.Method.entries, { it.label }) { vm.update(s.copy(bMethod = it)) }
        Picker("A priori", s.bProp, listOf(false, true), { if (it) "proportional to class weight" else "identical" }) { vm.update(s.copy(bProp = it)) }
        if (s.bMethod == BayesDiscriminant.Method.NONPAR) {
            NumField("Kernel h", s.bH, 100, hint = "auto") { vm.update(s.copy(bH = it)) }
            NumField("Max. training points / class", s.bCap.toString(), 190) { v -> v.toIntOrNull()?.let { vm.update(s.copy(bCap = it)) } }
        }
        Picker("Cross-validation", s.bFolds > 1, listOf(true, false), { if (it) "k-fold (stratified)" else "none" }) { vm.update(s.copy(bFolds = if (it) 10 else 0)) }
        if (s.bFolds > 1) NumField("k", s.bFolds.toString(), 60) { v -> v.toIntOrNull()?.let { if (it >= 2) vm.update(s.copy(bFolds = it)) } }
        NumField("Atypical if probability <", s.tauLow.toString(), 170) { v -> v.toDoubleOrNull()?.let { vm.update(s.copy(tauLow = it)) } }
    }
    val need = BayesDiscriminant.needed(s.bMethod, p)
    Hint("Training samples per class: " + per.withIndex().joinToString(" · ") { (i, n) -> "UC${i + 1} = $n" } +
        ". Indicative minimum per class with $p variables: ~${10 * p} (linear), ~${30 * p} (quadratic), ~${100 * p} (non-parametric).")
    if (per.any { it < need }) Warn("Some classes have fewer training samples than the indicative minimum for this method: prefer the linear rule, or widen the peaks (lower τ) in the density step.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(enabled = state.busy == null, onClick = { vm.validateBayes() }) { Text("Validate the rule") }
        Button(enabled = state.busy == null, onClick = { vm.assignBayes() }) { Text("Assign all the samples") }
    }
    state.validation?.let { v ->
        val k = src.classes.size
        val names = (1..k).map { "UC$it" }
        val md = BayesDiscriminant.metrics(v.direct, k)
        Text("Direct validation (training re-assigned): %.1f %% correct · balanced %.1f %%".format(md.acc * 100, md.bacc * 100), fontWeight = FontWeight.Bold)
        Confusion(v.direct, names)
        v.cv?.let { cv ->
            val mc = BayesDiscriminant.metrics(cv, k)
            Text("Cross-validation (${v.folds}-fold, stratified): %.1f %% correct · balanced %.1f %%".format(mc.acc * 100, mc.bacc * 100), fontWeight = FontWeight.Bold)
            Confusion(cv, names)
            Hint("The cross-validation is more pessimistic and more realistic: each sample is assigned by a rule built without it. A large gap with the direct validation means the rule over-fits." + if (v.skipped > 0) " ${v.skipped} fold(s) skipped." else "")
        }
        Hint("These scores only measure how well the rule reproduces the typical samples, the easiest ones by construction. Look at the atypical samples after “Assign all the samples”.")
    }
    state.bayes?.let { ResultBlock(it, state, onSave) }
}

@Composable
private fun Confusion(c: DoubleArray, names: List<String>) {
    val k = names.size
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        Row { Cell("true \\ assigned", 110); names.forEach { Cell(it, 52) } }
        for (i in 0 until k) Row {
            Cell(names[i], 110)
            for (j in 0 until k) Text(
                c[i * k + j].toInt().toString(), Modifier.width(52.dp).padding(2.dp), style = MaterialTheme.typography.bodySmall,
                fontWeight = if (i == j) FontWeight.Bold else FontWeight.Normal,
            )
        }
    }
}

// =============================================================== Linked view

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LinkedPanel(state: EfState, vm: ElectrofaciesViewModel) {
    val s = state.settings
    Warn("Linked view (EasyTrace approach): drag a rectangle on a crossplot, a range on the histogram or an interval on the log; the same samples are highlighted everywhere. Give them a colour with the palette: the colours stay on the samples in every view. Nothing is written into the wells.")
    val avail = Source.entries.filter { state.result(it) != null }
    if (avail.isEmpty()) { Hint("Run a clustering, create density classes or train a supervised model first."); return }
    val src = if (s.source in avail) s.source else avail.first()
    val r = state.result(src)!!
    if (state.selection?.size != r.dataset.n) LaunchedEffect(src) { vm.setSource(src) }
    val sel = state.selection?.takeIf { it.size == r.dataset.n } ?: BooleanArray(r.dataset.n)
    val mine = state.mine?.takeIf { it.size == r.dataset.n } ?: IntArray(r.dataset.n)
    val ds = r.dataset
    val keys = ds.keys
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Picker("Classes from", src, avail, { it.label + " · " + state.result(it)!!.method }) { vm.setSource(it) }
        Picker("Colours", s.colorMode, ColorMode.entries, { it.label }) { vm.update(s.copy(colorMode = it)) }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Palette:", style = MaterialTheme.typography.bodySmall)
        BRUSH.forEachIndexed { i, c ->
            Box(
                Modifier.size(28.dp).background(parseColor(c, Color.Gray))
                    .border(if (s.brush == i + 1) 3.dp else 1.dp, Color.Black).clickable { vm.update(s.copy(brush = i + 1)) },
            )
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(enabled = sel.any { it }, onClick = { vm.paint() }) { Text("Paint the selection") }
        OutlinedButton(onClick = { vm.clearSelection() }) { Text("Clear selection") }
        OutlinedButton(onClick = { vm.clearMine() }) { Text("Clear my colours") }
    }
    val nSel = sel.count { it }
    val perClass = IntArray(r.classes.size).also { a -> for (i in sel.indices) if (sel[i]) a[r.labels[i]]++ }
    Text(
        "$nSel selected of ${ds.n}" + if (nSel > 0) " — " + r.classes.withIndex().filter { perClass[it.index] > 0 }.joinToString(" · ") { (i, c) -> "${c.code}: ${perClass[i]} (%.0f %%)".format(perClass[i] * 100.0 / nSel) } else "",
        style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold,
    )
    val brush = parseColor(BRUSH[s.brush - 1], Color.Red).toArgb()
    val clsCol = r.classes.map { parseColor(it.color, Color.Gray).toArgb() }
    val grey = android.graphics.Color.rgb(0x9a, 0xa4, 0xad)
    val colorOf: (Int) -> Int = { i ->
        when {
            sel[i] -> brush
            s.colorMode == ColorMode.MINE && mine[i] > 0 -> parseColor(BRUSH[mine[i] - 1], Color.Gray).toArgb()
            s.colorMode == ColorMode.NONE -> grey
            else -> clsCol[r.labels[i]]
        }
    }
    val col = remember(state.linkVersion, s.colorMode, s.brush, src) { IntArray(ds.n) { colorOf(it) } }
    val p = ds.p
    fun column(j: Int) = DoubleArray(ds.n) { ds.raw[it * p + j] }
    // two crossplots
    listOf(Triple(s.lx1, s.ly1, 0), Triple(s.lx2, s.ly2, 1)).forEach { (x0, y0, w) ->
        if (w == 1 && p < 2) return@forEach
        val jx = x0.coerceAtMost(p - 1); val jy = y0.coerceAtMost(p - 1)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Picker("X", jx, keys.indices.toList(), { label(keys[it]) }) { vm.update(if (w == 0) s.copy(lx1 = it) else s.copy(lx2 = it)) }
            Picker("Y", jy, keys.indices.toList(), { label(keys[it]) }) { vm.update(if (w == 0) s.copy(ly1 = it) else s.copy(ly2 = it)) }
        }
        val xs = remember(r, jx) { column(jx) }; val ys = remember(r, jy) { column(jy) }
        val rx = robust(xs); val ry = robust(ys)
        ScatterCanvas(
            xs, ys, label(keys[jx]), label(keys[jy]), Modifier.fillMaxWidth().aspectRatio(1.2f), rangeX = rx, rangeY = ry,
            selected = sel, brushRect = { a, b -> vm.select { i -> xs[i] in min(a.x, b.x)..max(a.x, b.x) && ys[i] in min(a.y, b.y)..max(a.y, b.y) } },
        ) { col[it] }
    }
    // histogram
    val jh = s.lh.coerceAtMost(p - 1)
    Picker("Histogram", jh, keys.indices.toList(), { label(keys[it]) }) { vm.update(s.copy(lh = it)) }
    val hv = remember(r, jh) { column(jh) }
    Histogram(hv, r, sel, s.colorMode == ColorMode.NONE, brush, label(keys[jh]), robust(hv), Modifier.fillMaxWidth().height(240.dp)) { a, b -> vm.select { i -> hv[i] in min(a, b)..max(a, b) } }
    // log
    Text("Log: drag vertically to select an interval", style = MaterialTheme.typography.bodySmall)
    LinkLog(r, col, sel, state.display, state.tops, Modifier.fillMaxWidth().height(560.dp)) { a, b -> vm.select { i -> ds.depth[i] in min(a, b)..max(a, b) } }
}

/** Generic crossplot canvas; optional rectangle brushing (values in data units). */
@Composable
private fun ScatterCanvas(
    xs: DoubleArray, ys: DoubleArray, xLabel: String, yLabel: String, modifier: Modifier,
    rangeX: Pair<Double, Double>, rangeY: Pair<Double, Double>,
    selected: BooleanArray? = null, brushRect: ((Offset, Offset) -> Unit)? = null,
    pointColor: (Int) -> Int?,
) {
    val axis = MaterialTheme.colorScheme.onSurfaceVariant
    val l = 80f; val t = 14f; val b = 64f; val rgt = 16f
    var drag by remember { mutableStateOf<Pair<Offset, Offset>?>(null) }
    val gesture = if (brushRect == null) Modifier else Modifier.pointerInput(xs, ys, rangeX, rangeY) {
        fun toData(o: Offset): Offset {
            val pw = size.width - l - rgt; val ph = size.height - t - b
            val fx = ((o.x - l) / pw).coerceIn(0f, 1f); val fy = ((t + ph - o.y) / ph).coerceIn(0f, 1f)
            return Offset((rangeX.first + fx * (rangeX.second - rangeX.first)).toFloat(), (rangeY.first + fy * (rangeY.second - rangeY.first)).toFloat())
        }
        var start = Offset.Zero
        detectDragGestures(
            onDragStart = { start = it; drag = it to it },
            onDrag = { ch, _ -> drag = start to ch.position },
            onDragEnd = { drag?.let { (a, c) -> brushRect(toData(a), toData(c)) }; drag = null },
            onDragCancel = { drag = null },
        )
    }
    Canvas(modifier.then(gesture)) {
        val c = drawContext.canvas.nativeCanvas
        val pw = size.width - l - rgt; val ph = size.height - t - b
        val txt = Paint().apply { isAntiAlias = true; textSize = 22f; color = axis.toArgb() }
        val stroke = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = android.graphics.Color.BLACK }
        val grid = Paint().apply { strokeWidth = 1f; color = android.graphics.Color.rgb(0xee, 0xee, 0xee) }
        val dot = Paint().apply { isAntiAlias = true; style = Paint.Style.FILL }
        val (x0, x1) = rangeX; val (y0, y1) = rangeY
        fun px(v: Double) = l + ((v - x0) / (x1 - x0) * pw).toFloat()
        fun py(v: Double) = t + ph - ((v - y0) / (y1 - y0) * ph).toFloat()
        for (v in ticks(x0, x1, 5)) { c.drawLine(px(v), t, px(v), t + ph, grid); c.drawText(fmt(v), px(v) - 18f, t + ph + 24f, txt) }
        for (v in ticks(y0, y1, 5)) { c.drawLine(l, py(v), l + pw, py(v), grid); c.drawText(fmt(v), 2f, py(v) + 8f, txt) }
        c.drawRect(l, t, l + pw, t + ph, stroke)
        val n = xs.size
        val stride = max(1, n / 8000)
        for (pass in 0..1) {
            var i = 0
            while (i < n) {
                val isSel = selected?.get(i) == true
                val cc = pointColor(i)
                val front = isSel || (selected == null && cc != null)
                if ((pass == 1) == front) {
                    val xv = xs[i]; val yv = ys[i]
                    if (xv in x0..x1 && yv in y0..y1) {
                        dot.color = cc ?: android.graphics.Color.rgb(0xbd, 0xbd, 0xbd)
                        dot.alpha = if (front) 240 else 150
                        c.drawCircle(px(xv), py(yv), if (front) 4.2f else 3f, dot)
                    }
                }
                i += if (isSel) 1 else stride
            }
        }
        c.drawText(xLabel, l + pw / 2 - 40f, size.height - 8f, txt)
        c.save(); c.rotate(-90f, 22f, t + ph / 2); c.drawText(yLabel, 22f - 40f, t + ph / 2, txt); c.restore()
        drag?.let { (a, bb) ->
            val rp = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = android.graphics.Color.BLACK; pathEffect = android.graphics.DashPathEffect(floatArrayOf(8f, 6f), 0f) }
            c.drawRect(min(a.x, bb.x), min(a.y, bb.y), max(a.x, bb.x), max(a.y, bb.y), rp)
        }
    }
}

@Composable
private fun Histogram(v: DoubleArray, r: Classification, sel: BooleanArray, grey: Boolean, brush: Int, xLabel: String, range: Pair<Double, Double>, modifier: Modifier, onRange: (Double, Double) -> Unit) {
    val axis = MaterialTheme.colorScheme.onSurfaceVariant
    val l = 80f; val t = 10f; val b = 60f; val rgt = 16f
    val nb = 30; val k = r.classes.size
    val (r0, r1) = range
    val bw = (r1 - r0) / nb
    val cnt = Array(nb) { IntArray(k) }; val sc = IntArray(nb)
    for (i in v.indices) {
        val x = v[i]
        if (!(x >= r0 && x < r1 + 1e-12)) continue
        val bi = min(nb - 1, floor((x - r0) / bw).toInt())
        cnt[bi][r.labels[i]]++; if (sel[i]) sc[bi]++
    }
    val mx = max(1, cnt.maxOf { it.sum() })
    var drag by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    Canvas(
        modifier.pointerInput(v, range) {
            fun toData(x: Float): Double { val pw = size.width - l - rgt; return r0 + ((x - l) / pw).coerceIn(0f, 1f) * (r1 - r0) }
            var start = 0f
            detectDragGestures(
                onDragStart = { start = it.x; drag = it.x to it.x },
                onDrag = { ch, _ -> drag = start to ch.position.x },
                onDragEnd = { drag?.let { (a, c) -> onRange(toData(a), toData(c)) }; drag = null },
                onDragCancel = { drag = null },
            )
        },
    ) {
        val c = drawContext.canvas.nativeCanvas
        val pw = size.width - l - rgt; val ph = size.height - t - b
        val txt = Paint().apply { isAntiAlias = true; textSize = 22f; color = axis.toArgb() }
        val stroke = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = android.graphics.Color.DKGRAY }
        val fill = Paint().apply { style = Paint.Style.FILL }
        fun px(x: Double) = l + ((x - r0) / (r1 - r0) * pw).toFloat()
        fun py(n: Double) = t + ph - (n / mx * ph).toFloat()
        val tot = v.size.coerceAtLeast(1)
        for (pc in ticks(0.0, mx * 100.0 / tot, 4)) c.drawText("%.1f".format(pc), 4f, py(pc / 100 * tot) + 8f, txt)
        for (x in ticks(r0, r1, 5)) c.drawText(fmt(x), px(x) - 18f, t + ph + 24f, txt)
        for (bi in 0 until nb) {
            val xa = px(r0 + bi * bw); val xb = px(r0 + (bi + 1) * bw)
            var acc = 0
            for (cc in 0 until k) {
                val n = cnt[bi][cc]; if (n == 0) continue
                fill.color = if (grey) android.graphics.Color.rgb(0x9a, 0xa4, 0xad) else parseColor(r.classes[cc].color, Color.Gray).toArgb()
                c.drawRect(xa, py((acc + n).toDouble()), xb - 1f, py(acc.toDouble()), fill)
                c.drawRect(xa, py((acc + n).toDouble()), xb - 1f, py(acc.toDouble()), stroke)
                acc += n
            }
            if (sc[bi] > 0) {
                fill.color = brush
                val w = xb - xa
                c.drawRect(xa + w * 0.22f, py(sc[bi].toDouble()), xa + w * 0.78f, py(0.0), fill)
                c.drawRect(xa + w * 0.22f, py(sc[bi].toDouble()), xa + w * 0.78f, py(0.0), stroke)
            }
        }
        stroke.strokeWidth = 2f; stroke.color = android.graphics.Color.BLACK
        c.drawRect(l, t, l + pw, t + ph, stroke)
        c.drawText("$xLabel — % of the samples, stacked by class (selected = inner bar)", l, size.height - 8f, txt)
        drag?.let { (a, bb) ->
            fill.color = android.graphics.Color.argb(50, 0, 0, 0)
            c.drawRect(min(a, bb), t, max(a, bb), t + ph, fill)
        }
    }
}

/** Log of the linked view: input curves and the colour track (class, own colour or selection). */
@Composable
private fun LinkLog(r: Classification, col: IntArray, sel: BooleanArray, curves: List<Curve>, tops: List<com.reservoirgeoscience.mobile.model.Top>, modifier: Modifier, onInterval: (Double, Double) -> Unit) {
    val ds = r.dataset
    val top = 50f; val bottom = 10f
    val d0 = ds.depth.first(); val d1 = ds.depth.last()
    var drag by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    Box(
        modifier.pointerInput(ds) {
            fun toDepth(y: Float): Double { val h = size.height - top - bottom; return d0 + ((y - top) / h).coerceIn(0f, 1f) * (d1 - d0) }
            var start = 0f
            detectDragGestures(
                onDragStart = { start = it.y; drag = it.y to it.y },
                onDrag = { ch, _ -> drag = start to ch.position.y },
                onDragEnd = { drag?.let { (a, b) -> onInterval(toDepth(a), toDepth(b)) }; drag = null },
                onDragCancel = { drag = null },
            )
        },
    ) {
        ResultLog(r, curves, tops, Modifier.fillMaxSize(), colors = col, selection = sel)
        Canvas(Modifier.fillMaxSize()) {
            drag?.let { (a, b) ->
                drawRect(Color(0x33000000), topLeft = Offset(0f, min(a, b)), size = androidx.compose.ui.geometry.Size(size.width, abs(b - a)))
            }
        }
    }
}

// =============================================================== Supervised

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SupervisedPanel(state: EfState, vm: ElectrofaciesViewModel, onSave: (Classification) -> Unit) {
    val s = state.settings
    val par = s.sup
    Warn("Supervised: learns to recognise the facies described on core (or a facies curve) from the logs. The model never modifies your core description; its outputs are always proposals.")
    val options = listOf<LabelSource>(LabelSource.CoreFacies) + state.discreteCurves.map { LabelSource.DiscreteCurve(it) }
    Picker("Target", s.labels, options, { when (it) { LabelSource.CoreFacies -> "core facies (${state.coreBeds} beds)"; is LabelSource.DiscreteCurve -> "curve ${it.name}" } }) {
        vm.update(s.copy(labels = it, use = emptyMap(), group = emptyMap()))
    }
    NumField("Minimum count per class", s.minN.toString(), 180) { v -> v.toIntOrNull()?.let { vm.update(s.copy(minN = it, use = emptyMap())) } }
    Text("Core classes (tick those to learn; give the same group name to two classes to merge them)", style = MaterialTheme.typography.titleSmall)
    if (state.labelCounts.isEmpty()) Hint("No labelled sample in this interval with these curves.")
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        if (state.labelCounts.isNotEmpty()) Row { Cell("Use", 50); Cell("Class", 120); Cell("Group", 140); Cell("Samples", 70) }
        state.labelCounts.forEach { (name, n) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(50.dp)) { Checkbox(s.use[name] ?: (n >= s.minN), { vm.update(s.copy(use = s.use + (name to it))) }) }
                Cell(name, 120)
                Box(Modifier.width(140.dp).padding(2.dp)) { SmallField(s.group[name] ?: name) { vm.update(s.copy(group = s.group + (name to it))) } }
                Cell("$n", 70)
            }
        }
    }
    val groups = HashMap<String, Int>()
    state.labelCounts.forEach { (name, n) -> if (s.use[name] ?: (n >= s.minN)) { val g = (s.group[name] ?: name).trim().ifEmpty { name }; groups[g] = (groups[g] ?: 0) + n } }
    if (groups.size < 2) Warn("At least 2 classes must be kept.")
    if (groups.size >= 2 && groups.values.max() / groups.values.min().coerceAtLeast(1) > 10) Warn("Strong class imbalance (ratio ${groups.values.max() / groups.values.min().coerceAtLeast(1)}:1). Keep the balanced weights and judge performance per class, not by overall accuracy.")
    Hint("${groups.size} class(es) kept, ${groups.values.sum()} labelled samples.")
    HorizontalDivider()
    Picker("Algorithm", par.algo, Supervised.Algo.entries, { it.label }) { vm.update(s.copy(sup = par.copy(algo = it))) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (par.algo) {
            Supervised.Algo.RF -> {
                NumField("Trees", par.nTrees.toString(), 80) { v -> v.toIntOrNull()?.let { vm.update(s.copy(sup = par.copy(nTrees = it.coerceIn(5, 500)))) } }
                NumField("Max depth", par.maxDepth.toString(), 90) { v -> v.toIntOrNull()?.let { vm.update(s.copy(sup = par.copy(maxDepth = it.coerceIn(1, 30)))) } }
                NumField("Min leaf", par.minLeaf.toString(), 80) { v -> v.toIntOrNull()?.let { vm.update(s.copy(sup = par.copy(minLeaf = it.coerceIn(1, 100)))) } }
                NumField("Variables per split (0 = auto)", par.mtry.toString(), 190) { v -> v.toIntOrNull()?.let { vm.update(s.copy(sup = par.copy(mtry = it.coerceAtLeast(0)))) } }
            }
            Supervised.Algo.GB -> {
                NumField("Rounds", par.rounds.toString(), 80) { v -> v.toIntOrNull()?.let { vm.update(s.copy(sup = par.copy(rounds = it.coerceIn(5, 500)))) } }
                NumField("Depth", par.gbDepth.toString(), 70) { v -> v.toIntOrNull()?.let { vm.update(s.copy(sup = par.copy(gbDepth = it.coerceIn(1, 10)))) } }
                NumField("Learning rate", par.lr.toString(), 110) { v -> v.toDoubleOrNull()?.let { if (it > 0) vm.update(s.copy(sup = par.copy(lr = it))) } }
                NumField("Min leaf", par.minLeaf.toString(), 80) { v -> v.toIntOrNull()?.let { vm.update(s.copy(sup = par.copy(minLeaf = it.coerceIn(1, 100)))) } }
            }
            Supervised.Algo.MAJOR -> Hint("Reference: always predicts the most frequent class. A model must do clearly better.")
        }
        Picker("Class weights", par.balanced, listOf(true, false), { if (it) "balanced (recommended)" else "none" }) { vm.update(s.copy(sup = par.copy(balanced = it))) }
        NumField("Max. samples", par.maxTrain.toString(), 110) { v -> v.toIntOrNull()?.let { vm.update(s.copy(sup = par.copy(maxTrain = it.coerceIn(500, 100000)))) } }
        NumField("Seed", par.seed.toString(), 80) { v -> v.toIntOrNull()?.let { vm.update(s.copy(sup = par.copy(seed = it))) } }
    }
    Button(enabled = state.busy == null && groups.size >= 2 && s.inputs.isNotEmpty(), onClick = { vm.train() }) { Text("Train the model") }
    val d = state.diag
    val r = state.supervised
    if (d != null && r != null) {
        HorizontalDivider()
        Warn("The values below describe the fit to the training data (optimistic, because samples close in depth resemble each other): they do not measure the prediction performance.")
        Column(Modifier.horizontalScroll(rememberScrollState())) {
            Row { Cell("Class", 120); Cell("Samples", 70); Cell("Weight", 65); Cell("Recall (training)", 120); if (d.oob != null) Cell("Recall OOB", 90) }
            d.names.forEachIndexed { k, name ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.width(120.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(11.dp).background(parseColor(r.classes[k].color, Color.Gray))); Text(" $name", style = MaterialTheme.typography.bodySmall)
                    }
                    Cell("${d.counts[k]}", 70); Cell("%.2f".format(d.weights[k]), 65)
                    Cell(d.resub.recall[k]?.let { "%.3f".format(it) } ?: "–", 120)
                    if (d.oob != null) Cell(d.oob?.recall?.getOrNull(k)?.let { "%.3f".format(it) } ?: "–", 90)
                }
            }
        }
        if (par.algo != Supervised.Algo.MAJOR) {
            Text("Variable importance (" + (if (par.algo == Supervised.Algo.GB) "frequency of use in the splits" else "mean impurity decrease") + ", indicative)", style = MaterialTheme.typography.titleSmall)
            r.dataset.keys.indices.sortedByDescending { d.importance[it] }.forEach { j ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Cell(r.dataset.keys[j], 90); Cell("%.1f %%".format(d.importance[j] * 100), 70)
                    Box(Modifier.height(10.dp).width((d.importance[j] * 200).dp).background(Color(0xFF1F4E79)))
                }
            }
        }
        ResultBlock(r, state, onSave)
    }
}

// =============================================================== shared

@Composable
private fun ResultBlock(r: Classification, state: EfState, onSave: (Classification) -> Unit) {
    HorizontalDivider()
    Text("${r.method} · ${r.dataset.n} samples, step %.3f m".format(r.dataset.step), fontWeight = FontWeight.Bold)
    r.quality?.let { q ->
        Text(
            "Silhouette " + (q.silhouette?.let { "%.2f".format(it) } ?: "–") + " · Davies–Bouldin " + (q.db?.let { "%.2f".format(it) } ?: "–") +
                " · Calinski–Harabasz " + (q.ch?.let { "%.0f".format(it) } ?: "–"),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    r.details.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
    r.dataset.notes.forEach { Hint(it) }
    ClassTable(r)
    OutlinedButton(onClick = { onSave(r) }) { Text("Save as curve") }
    ResultLog(r, state.display, state.tops, Modifier.fillMaxWidth().height(640.dp))
}

@Composable
private fun ClassTable(r: Classification) {
    val keys = r.dataset.keys
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        Row {
            Cell("Class", 120); Cell("n", 60); Cell("%", 50); Cell("m", 60)
            if (r.confidence != null) Cell("Mean prob.", 80)
            keys.forEach { Cell("$it P50 [P25–P75]", 150) }
        }
        r.classes.forEachIndexed { ci, c ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.width(120.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).background(parseColor(c.color, Color.Gray)))
                    Text(" ${c.code}", style = MaterialTheme.typography.bodySmall)
                }
                Cell("${c.n}", 60); Cell("%.1f".format(c.pct), 50); Cell("%.1f".format(c.thickness), 60)
                r.confidence?.let { cf ->
                    var sm = 0.0; var ct = 0
                    for (i in cf.indices) if (r.labels[i] == ci) { sm += cf[i]; ct++ }
                    Cell(if (ct > 0) "%.2f".format(sm / ct) else "–", 80)
                }
                keys.indices.forEach { j -> Cell("${fmt(c.med[j])} [${fmt(c.q1[j])}–${fmt(c.q3[j])}]", 150) }
            }
        }
    }
}

/**
 * Input curves (one track each, P1–P99 scale, log for resistivity), the
 * class track and, when available, the probability track. [colors] replaces
 * the class colours (Linked view).
 */
@Composable
private fun ResultLog(
    r: Classification, curves: List<Curve>, tops: List<com.reservoirgeoscience.mobile.model.Top>, modifier: Modifier,
    colors: IntArray? = null, selection: BooleanArray? = null,
) {
    val ds = r.dataset
    val axis = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(modifier) {
        if (ds.n == 0) return@Canvas
        val top = 50f; val bottom = 10f
        val d0 = ds.depth.first(); val d1 = ds.depth.last()
        val h = size.height - top - bottom
        fun y(d: Double) = top + ((d - d0) / (d1 - d0).coerceAtLeast(1e-6) * h).toFloat()
        val depthW = 110f
        val classW = 90f
        val probW = if (r.confidence != null && colors == null) 80f else 0f
        val tw = (size.width - depthW - classW - probW) / curves.size.coerceAtLeast(1)
        val c = drawContext.canvas.nativeCanvas
        val text = Paint().apply { isAntiAlias = true; textSize = 24f; color = axis.toArgb() }
        val line = Paint().apply { isAntiAlias = true; style = Paint.Style.STROKE; strokeWidth = 2f; color = android.graphics.Color.BLACK }
        val fill = Paint().apply { style = Paint.Style.FILL }
        // depth ticks
        val span = d1 - d0
        val stepT = listOf(1.0, 2.0, 5.0, 10.0, 20.0, 50.0, 100.0, 200.0).firstOrNull { span / it <= 12 } ?: 500.0
        var t = ceil(d0 / stepT) * stepT
        while (t <= d1) { c.drawText("%.0f".format(t), 4f, y(t) + 8f, text); c.drawLine(depthW - 10f, y(t), depthW, y(t), line); t += stepT }
        // curves
        curves.forEachIndexed { i, cv ->
            val x0 = depthW + i * tw
            val isLog = ElectrofaciesML.canonOf(cv.name) == ElectrofaciesML.Canon.RES
            val vals = cv.values.filterIndexed { k, v -> cv.depths[k] in d0..d1 && ElectrofaciesML.sentinel(v) != null && (!isLog || v > 0) }
            val rg = Crossplot.robustRange(vals, positiveOnly = isLog) ?: return@forEachIndexed
            val a = if (isLog) log10(rg.start) else rg.start
            val b = if (isLog) log10(rg.endInclusive) else rg.endInclusive
            c.drawText(cv.name, x0 + 4f, 30f, text)
            line.color = android.graphics.Color.LTGRAY; c.drawRect(x0, top, x0 + tw, top + h, line)
            line.color = parseColor(ElectrofaciesML.PALETTE[(i + 2) % ElectrofaciesML.PALETTE.size], Color.Black).toArgb()
            var px = Float.NaN; var py = Float.NaN
            val stride = (cv.depths.size / 3000).coerceAtLeast(1)
            var k = 0
            while (k < cv.depths.size) {
                val d = cv.depths[k]; val v = ElectrofaciesML.sentinel(cv.values[k])
                if (d in d0..d1 && v != null && (!isLog || v > 0)) {
                    val tv = if (isLog) log10(v) else v
                    val xx = x0 + ((tv - a) / (b - a).coerceAtLeast(1e-9) * tw).toFloat().coerceIn(0f, tw)
                    val yy = y(d)
                    if (!px.isNaN() && yy - py < 20f) c.drawLine(px, py, xx, yy, line)
                    px = xx; py = yy
                } else { px = Float.NaN }
                k += stride
            }
            line.color = android.graphics.Color.BLACK
        }
        // selected intervals of the linked view, across the curve tracks
        if (selection != null) {
            fill.color = android.graphics.Color.argb(40, 0, 0, 0)
            for (i in 0 until ds.n) if (selection[i]) c.drawRect(depthW, y(ds.depth[i] - ds.step / 2), size.width - classW, y(ds.depth[i] + ds.step / 2) + 0.5f, fill)
        }
        // class track
        val xc = size.width - classW - probW
        c.drawText(if (colors != null) "Colour" else "Class", xc + 4f, 30f, text)
        for (i in 0 until ds.n) {
            val ya = y(ds.depth[i] - ds.step / 2).coerceAtLeast(top)
            val yb = y(ds.depth[i] + ds.step / 2).coerceAtMost(top + h)
            fill.color = colors?.get(i) ?: parseColor(r.classes[r.labels[i]].color, Color.Gray).toArgb()
            c.drawRect(xc, ya, xc + classW, yb + 0.5f, fill)
        }
        // probability track (0 to 1)
        if (probW > 0) {
            val cf = r.confidence!!
            val xp = size.width - probW
            c.drawText("Prob.", xp + 4f, 30f, text)
            line.color = android.graphics.Color.LTGRAY; c.drawRect(xp, top, size.width, top + h, line)
            fill.color = android.graphics.Color.rgb(0x1f, 0x4e, 0x79)
            for (i in 0 until ds.n) {
                val ya = y(ds.depth[i] - ds.step / 2).coerceAtLeast(top)
                val yb = y(ds.depth[i] + ds.step / 2).coerceAtMost(top + h)
                c.drawRect(xp, ya, xp + (cf[i] * (probW - 4f)).toFloat(), yb + 0.5f, fill)
            }
            line.color = android.graphics.Color.BLACK
        }
        drawTops(c, tops, ::y, depthW, size.width, top, top + h, labels = true, labelX = depthW + 4f)
    }
}

@Composable
private fun Cell(t: String, w: Int) = Text(t, Modifier.width(w.dp).padding(2.dp), style = MaterialTheme.typography.bodySmall)

@Composable
private fun Hint(t: String) = Text(t, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Warn(t: String) = Text(
    t, Modifier.fillMaxWidth().background(Color(0xFFFFF4E5)).padding(8.dp),
    style = MaterialTheme.typography.bodySmall, color = Color(0xFF5D4037),
)

/** Text field that keeps what is typed and reports each change. */
@Composable
private fun NumField(label: String, value: String, width: Int, hint: String = "", onChange: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    OutlinedTextField(
        text, { text = it; onChange(it) }, Modifier.width(width.dp), label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        placeholder = { if (hint.isNotEmpty()) Text(hint) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        textStyle = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun SmallField(value: String, onChange: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    OutlinedTextField(text, { text = it; onChange(it) }, singleLine = true, textStyle = MaterialTheme.typography.bodySmall)
}

@Composable
private fun <T> Picker(label: String, value: T, options: List<T>, text: (T) -> String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text("$label: ${text(value)}") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { o -> DropdownMenuItem(text = { Text(text(o)) }, onClick = { open = false; onPick(o) }) }
        }
    }
}

private fun label(key: String) = if (ElectrofaciesML.canonOf(key) == ElectrofaciesML.Canon.RES) "log10 $key" else key

private fun fmt(v: Double?): String = when {
    v == null || !v.isFinite() -> "–"
    abs(v) >= 100 -> "%.0f".format(v)
    abs(v) >= 1 -> "%.2f".format(v)
    else -> "%.3f".format(v)
}

private fun mm(a: DoubleArray): Pair<Double, Double> {
    val lo = a.minOrNull() ?: 0.0; var hi = a.maxOrNull() ?: 1.0
    if (hi <= lo) hi = lo + 1
    return lo to hi
}

/** P0.5–P99.5 range, as lkRange in Windows. */
private fun robust(a: DoubleArray): Pair<Double, Double> {
    val v = a.filter { it.isFinite() }.sorted()
    if (v.isEmpty()) return 0.0 to 1.0
    var lo = v[floor(v.size * 0.005).toInt()]; var hi = v[min(v.size - 1, floor(v.size * 0.995).toInt())]
    if (hi <= lo) { lo = v.first(); hi = v.last() + 1e-9 }
    return lo to hi
}

private fun ticks(a: Double, b: Double, m: Int): List<Double> {
    if (!(b > a)) return emptyList()
    var st = 10.0.pow(floor(log10((b - a) / m)))
    val q = (b - a) / m / st
    st *= if (q < 1.5) 1.0 else if (q < 3) 2.0 else if (q < 7) 5.0 else 10.0
    val out = ArrayList<Double>()
    var v = ceil(a / st) * st
    while (v <= b + st * 1e-9) { out += v; v += st }
    return out
}

private typealias Curve = com.reservoirgeoscience.mobile.model.Curve
