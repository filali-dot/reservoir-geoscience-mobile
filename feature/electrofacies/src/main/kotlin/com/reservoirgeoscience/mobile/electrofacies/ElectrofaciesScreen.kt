package com.reservoirgeoscience.mobile.electrofacies

import android.graphics.Paint
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reservoirgeoscience.mobile.compute.Crossplot
import com.reservoirgeoscience.mobile.compute.ElectrofaciesML
import com.reservoirgeoscience.mobile.welllog.drawTops
import com.reservoirgeoscience.mobile.welllog.parseColor
import kotlin.math.log10
import kotlin.math.roundToInt

/** Electrofacies: K-Means (unsupervised) or Random Forest trained on facies (supervised), as in the Windows ML module. */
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
    var saveDialog by remember { mutableStateOf(false) }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Input curves", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            state.curveNames.filter { it !in state.discreteCurves }.forEach { n ->
                val on = n in s.inputs
                FilterChip(on, { vm.update(s.copy(inputs = if (on) s.inputs - n else s.inputs + n)) }, { Text(n) })
            }
        }
        Hint("Resistivities are used in log10. Missing values (-999.25) and out-of-range values are removed, as in Windows.")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Picker("Interval", s.zone, state.zones.indices.toList(), { state.zones.getOrNull(it)?.name ?: "" }) { vm.update(s.copy(zone = it)) }
            Picker("Normalisation", s.norm, ElectrofaciesML.Norm.entries, { mapOf(ElectrofaciesML.Norm.ROBUST to "robust (median, IQR)", ElectrofaciesML.Norm.Z to "z-score", ElectrofaciesML.Norm.NONE to "none")[it]!! }) {
                vm.update(s.copy(norm = it))
            }
        }

        HorizontalDivider()
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(s.method == Method.KMEANS, { vm.update(s.copy(method = Method.KMEANS)) }, { Text("K-Means (unsupervised)") })
            FilterChip(s.method == Method.SUPERVISED, { vm.update(s.copy(method = Method.SUPERVISED)) }, { Text("Supervised (Random Forest)") })
        }
        if (s.method == Method.KMEANS) {
            Text("Number of classes k = ${s.k}")
            Slider(s.k.toFloat(), { vm.update(s.copy(k = it.roundToInt())) }, valueRange = 2f..10f, steps = 7)
            OutlinedButton(enabled = state.busy == null, onClick = { vm.scanK() }) { Text("Help me choose k") }
            if (state.scan.isNotEmpty()) ScanTable(state.scan)
        } else {
            val src = s.labels
            val options = listOf<LabelSource>(LabelSource.CoreFacies) + state.discreteCurves.map { LabelSource.DiscreteCurve(it) }
            Picker("Training facies", src, options, { when (it) { LabelSource.CoreFacies -> "core descriptions (${state.coreBeds} beds with facies)"; is LabelSource.DiscreteCurve -> "curve ${it.name}" } }) {
                vm.update(s.copy(labels = it))
            }
            Text("Trees: ${s.trees}")
            Slider(s.trees.toFloat(), { vm.update(s.copy(trees = (it / 10).roundToInt() * 10)) }, valueRange = 20f..200f, steps = 17)
            Hint("The forest learns the facies where they are known (core or facies curve) and classifies the whole interval. Scores are out-of-bag, as in Windows.")
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(enabled = state.busy == null && s.inputs.isNotEmpty(), onClick = { vm.run() }) { Text("Run") }
            state.busy?.let { CircularProgressIndicator(Modifier.size(22.dp)); Text(it) }
        }

        state.result?.let { r ->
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
            OutlinedButton(onClick = { saveDialog = true }) { Text("Save as curve") }
            ResultLog(r, state.display, state.tops, Modifier.fillMaxWidth().height(640.dp))
        }
    }
    if (saveDialog) {
        val def = if (s.method == Method.KMEANS) "EF_KM${s.k}" else "EF_RF"
        var name by remember { mutableStateOf(def) }
        AlertDialog(
            onDismissRequest = { saveDialog = false },
            title = { Text("Save as curve") },
            text = {
                Column {
                    OutlinedTextField(name, { name = it.uppercase().filter { c -> c.isLetterOrDigit() || c == '_' } }, label = { Text("Curve name") }, singleLine = true)
                    Hint("Class 1 = first class of the table, 2 = second… The curve appears in the Well Log Viewer.")
                }
            },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { saveDialog = false; vm.saveCurve(name) }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { saveDialog = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ScanTable(scan: List<Pair<Int, ElectrofaciesML.Quality>>) {
    val best = scan.maxByOrNull { it.second.silhouette ?: -1.0 }?.first
    Column {
        Text("k   silhouette (high = better)   Davies–Bouldin (low = better)", style = MaterialTheme.typography.labelSmall)
        scan.forEach { (k, q) ->
            Text(
                "$k   ${q.silhouette?.let { "%.3f".format(it) } ?: "–"}   ${q.db?.let { "%.3f".format(it) } ?: "–"}" + if (k == best) "   ← best silhouette" else "",
                style = MaterialTheme.typography.bodySmall, fontWeight = if (k == best) FontWeight.Bold else FontWeight.Normal,
            )
        }
    }
}

@Composable
private fun ClassTable(r: ElectrofaciesML.Classification) {
    val keys = r.dataset.keys
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        Row {
            Cell("Class", 90); Cell("n", 60); Cell("%", 50); Cell("m", 60)
            keys.forEach { Cell("$it P50 [P25–P75]", 150) }
        }
        r.classes.forEach { c ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.width(90.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).background(parseColor(c.color, Color.Gray)))
                    Text(" ${c.code}", style = MaterialTheme.typography.bodySmall)
                }
                Cell("${c.n}", 60); Cell("%.1f".format(c.pct), 50); Cell("%.1f".format(c.thickness), 60)
                keys.indices.forEach { j -> Cell("${fmt(c.med[j])} [${fmt(c.q1[j])}–${fmt(c.q3[j])}]", 150) }
            }
        }
    }
}

@Composable
private fun Cell(t: String, w: Int) = Text(t, Modifier.width(w.dp).padding(2.dp), style = MaterialTheme.typography.bodySmall)

private fun fmt(v: Double): String = when {
    !v.isFinite() -> "–"
    kotlin.math.abs(v) >= 100 -> "%.0f".format(v)
    kotlin.math.abs(v) >= 1 -> "%.2f".format(v)
    else -> "%.3f".format(v)
}

/** Input curves (one track each, P1–P99 scale, log for resistivity) and the class track. */
@Composable
private fun ResultLog(r: ElectrofaciesML.Classification, curves: List<Curve>, tops: List<com.reservoirgeoscience.mobile.model.Top>, modifier: Modifier) {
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
        val tw = (size.width - depthW - classW) / curves.size.coerceAtLeast(1)
        val c = drawContext.canvas.nativeCanvas
        val text = Paint().apply { isAntiAlias = true; textSize = 24f; color = axis.toArgb() }
        val line = Paint().apply { isAntiAlias = true; style = Paint.Style.STROKE; strokeWidth = 2f; color = android.graphics.Color.BLACK }
        val fill = Paint().apply { style = Paint.Style.FILL }
        // depth ticks
        val span = d1 - d0
        val stepT = listOf(1.0, 2.0, 5.0, 10.0, 20.0, 50.0, 100.0, 200.0).first { span / it <= 12 }
        var t = kotlin.math.ceil(d0 / stepT) * stepT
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
        // class track
        val xc = size.width - classW
        c.drawText("Class", xc + 4f, 30f, text)
        for (i in 0 until ds.n) {
            val ya = y(ds.depth[i] - ds.step / 2).coerceAtLeast(top)
            val yb = y(ds.depth[i] + ds.step / 2).coerceAtMost(top + h)
            fill.color = parseColor(r.classes[r.labels[i]].color, Color.Gray).toArgb()
            c.drawRect(xc, ya, size.width, yb + 0.5f, fill)
        }
        // well tops across all tracks, names in the first curve track
        drawTops(c, tops, ::y, depthW, size.width, top, top + h, labels = true, labelX = depthW + 4f)
    }
}

@Composable
private fun Hint(t: String) = Text(t, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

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

private typealias Curve = com.reservoirgeoscience.mobile.model.Curve
