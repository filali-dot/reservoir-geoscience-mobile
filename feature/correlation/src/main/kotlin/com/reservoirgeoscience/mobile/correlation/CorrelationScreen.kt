package com.reservoirgeoscience.mobile.correlation

import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.reservoirgeoscience.mobile.compute.Correlation
import com.reservoirgeoscience.mobile.welllog.parseColor
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Well Correlation: several wells side by side (coded facies blocks, log
 * curves, tops joined between neighbouring wells), absolute MD or flattened on
 * a top. Read-only, as in the Windows software.
 */
@Composable
fun CorrelationScreen(vm: CorrelationViewModel, modifier: Modifier = Modifier) {
    val state by vm.state.collectAsStateWithLifecycle()
    var dialog by remember { mutableStateOf<String?>(null) }
    var table by remember { mutableStateOf(false) }
    if (state.loading) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(onClick = { dialog = "wells" }) { Text("Wells (${state.selected.size})") }
            OutlinedButton(onClick = { dialog = "curves" }) { Text("Curves (${state.curves.size})") }
            OutlinedButton(onClick = { dialog = "tops" }) { Text("Tops (${state.tops.size})") }
            DatumPicker(state, vm::setDatum)
            TextButton(onClick = { vm.autoFit() }) { Text("Fit") }
            FilterChip(state.labels, { vm.setLabels(!state.labels) }, { Text("Labels") })
            FilterChip(state.connections, { vm.setConnections(!state.connections) }, { Text("Links") })
            FilterChip(table, { table = !table }, { Text("Thickness table") })
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.notes.forEach { Text(it, Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, color = Color(0xFF8A5A00)) }
        when {
            state.selected.isEmpty() -> Text("Select at least one well.", Modifier.padding(16.dp))
            table -> ThicknessTable(state)
            else -> CorrelationChart(state, Modifier.fillMaxSize())
        }
    }
    when (dialog) {
        "wells" -> WellsDialog(state, vm) { dialog = null }
        "curves" -> CurvesDialog(state, vm) { dialog = null }
        "tops" -> TopsDialog(state, vm) { dialog = null }
    }
}

@Composable
private fun DatumPicker(state: CorrState, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text(state.datum?.let { "Flatten: $it" } ?: "Datum: MD") }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text("Absolute MD") }, onClick = { open = false; onPick(null) })
            state.topNames.forEach { t ->
                DropdownMenuItem(text = { Text("Flatten on ${t.name} (${t.wells})") }, onClick = { open = false; onPick(t.name) })
            }
        }
    }
}

/* ---------------- chart ---------------- */

@Composable
private fun CorrelationChart(state: CorrState, modifier: Modifier) {
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val h0 = 64f * density
    var viewTop by remember { mutableStateOf(state.from) }
    var pxPerM by remember { mutableFloatStateOf(2f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var heightPx by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(state.fitId, heightPx) {
        if (heightPx > 0f) {
            viewTop = state.from
            pxPerM = ((heightPx - h0 - 8f) / (state.to - state.from).coerceAtLeast(10.0)).toFloat().coerceIn(0.02f, 60f)
        }
    }
    val fw = 34f * density
    val lw = 70f * density
    val ax = 44f * density
    val gap = 34f * density
    val coded = state.curves.filter { Correlation.isCoded(it) }.sorted()
    val logs = state.curveNames.filter { it in state.curves && !Correlation.isCoded(it) }
    val tw = max(coded.size * fw + logs.size * lw, 40f * density)
    val totalW = 6f * density + state.wells.size * (ax + tw + gap)
    val totalWidth by rememberUpdatedState(totalW)

    Canvas(
        modifier
            .background(Color.White)
            .onSizeChanged { heightPx = it.height.toFloat() }
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    if (zoom != 1f) {
                        val dAt = viewTop + (centroid.y - h0) / pxPerM
                        pxPerM = (pxPerM * zoom).coerceIn(0.02f, 60f)
                        viewTop = dAt - (centroid.y - h0) / pxPerM
                    }
                    viewTop -= pan.y / pxPerM
                    offsetX = (offsetX - pan.x).coerceIn(0f, max(0f, totalWidth - size.width))
                }
            }
    ) {
        val c = drawContext.canvas.nativeCanvas
        val bottom = size.height - 4f
        val top = viewTop
        val base = viewTop + (bottom - h0) / pxPerM
        fun y(d: Double) = (h0 + (d - top) * pxPerM).toFloat()
        val text = Paint().apply { isAntiAlias = true; color = android.graphics.Color.BLACK; textSize = 10f * density }
        val bold = Paint(text).apply { isFakeBoldText = true; textSize = 12f * density; textAlign = Paint.Align.CENTER }
        val small = Paint(text).apply { textSize = 8f * density }
        val grid = Paint().apply { color = 0xFFE3E3E3.toInt(); strokeWidth = 1f }
        val frame = Paint().apply { isAntiAlias = true; style = Paint.Style.STROKE; color = 0xFF333333.toInt(); strokeWidth = 1.5f }
        val sep = Paint().apply { color = 0xFF555555.toInt(); strokeWidth = 1f }
        val fill = Paint().apply { style = Paint.Style.FILL }
        val curvePaint = Paint().apply { isAntiAlias = true; style = Paint.Style.STROKE; strokeWidth = 1.6f }
        val gs = Correlation.gridStep(pxPerM.toDouble(), 38.0 * density)

        data class Pos(val w: ShownWell, val x0: Float, val x1: Float)
        val pos = ArrayList<Pos>()
        var x = 6f * density - offsetX.coerceAtMost(max(0f, totalW - size.width))
        for (w in state.wells) {
            val x0 = x + ax
            val x1 = x0 + tw
            pos += Pos(w, x0, x1)
            if (x1 >= 0 && x0 - ax <= size.width) {
                // body frame and depth grid
                c.drawRect(x0, h0, x1, bottom, frame)
                var d = kotlin.math.ceil(top / gs) * gs
                while (d <= base) {
                    val yy = y(d)
                    c.drawLine(x0 - 6f * density, yy, x0, yy, sep)
                    c.drawLine(x0, yy, x1, yy, grid)
                    small.textAlign = Paint.Align.RIGHT
                    c.drawText(d.roundToInt().toString(), x0 - 8f * density, yy + 3f * density, small)
                    d += gs
                }
                small.textAlign = Paint.Align.LEFT
                c.save()
                c.clipRect(x0, h0, x1, bottom)
                var tx = x0
                for (n in coded) {
                    w.curves[n]?.let { cv ->
                        for (b in Correlation.blocks(cv, w.reference + top - 1, w.reference + base + 1)) {
                            fill.color = parseColor(Correlation.codeColor(n, b.code), Color.LightGray).toArgb()
                            val ya = y(b.top - w.reference)
                            val yb = y(b.base - w.reference)
                            c.drawRect(tx, ya, tx + fw, max(yb, ya + 0.5f), fill)
                        }
                    }
                    tx += fw
                    c.drawLine(tx, h0, tx, bottom, sep)
                }
                for (n in logs) {
                    val sc = state.scales[n]
                    val cv = w.curves[n]
                    if (sc != null && cv != null) drawCurve(c, cv, sc, w.reference, top, base, tx, lw, ::y, pxPerM, curvePaint, fill)
                    tx += lw
                    c.drawLine(tx, h0, tx, bottom, sep)
                }
                c.restore()
            }
            x = x1 + gap
        }

        // tops: lines in each well, labels, links between neighbouring wells
        val topPaint = Paint().apply { isAntiAlias = true; strokeWidth = 2f * density * 0.8f }
        val label = Paint().apply { isAntiAlias = true; textSize = 9f * density; isFakeBoldText = true }
        val halo = Paint(label).apply { style = Paint.Style.STROKE; strokeWidth = 4f; color = android.graphics.Color.WHITE }
        c.save()
        c.clipRect(0f, h0, size.width, bottom)
        for (t in state.topNames) {
            if (t.name !in state.tops) continue
            var prev: Pair<Float, Float>? = null
            for (p in pos) {
                val tt = p.w.tops.firstOrNull { it.name == t.name }
                if (tt == null) { prev = null; continue }
                val yy = y(tt.depth - p.w.reference)
                if (yy < h0 - 1 || yy > bottom) { prev = null; continue }
                val col = parseColor(tt.color ?: t.color, Color(0xFFCC0000)).toArgb()
                topPaint.color = col
                c.drawLine(p.x0, yy, p.x1, yy, topPaint)
                if (state.labels) {
                    label.color = col
                    c.drawText(t.name, p.x0 + 3f, yy - 3f, halo)
                    c.drawText(t.name, p.x0 + 3f, yy - 3f, label)
                }
                if (state.connections && prev != null) c.drawLine(prev.first, prev.second, p.x0, yy, topPaint)
                prev = p.x1 to yy
            }
        }
        c.restore()

        // header, drawn last so that it stays on top
        fill.color = android.graphics.Color.WHITE
        c.drawRect(0f, 0f, size.width, h0, fill)
        for (p in pos) {
            if (p.x1 < 0 || p.x0 - ax > size.width) continue
            c.drawText(p.w.name, (p.x0 + p.x1) / 2, 14f * density, bold)
            if (state.datum != null) {
                small.textAlign = Paint.Align.CENTER
                small.color = 0xFF666666.toInt()
                c.drawText("datum ${state.datum} @ ${"%.1f".format(p.w.reference)} m MD", (p.x0 + p.x1) / 2, 26f * density, small)
                small.color = android.graphics.Color.BLACK
            }
            var tx = p.x0
            small.textAlign = Paint.Align.CENTER
            for (n in coded) {
                small.isFakeBoldText = true
                c.drawText(Correlation.shortName(n), tx + fw / 2, h0 - 6f * density, small)
                small.isFakeBoldText = false
                tx += fw
            }
            for (n in logs) {
                val sc = state.scales[n] ?: continue
                small.color = parseColor(sc.color, Color.Black).toArgb()
                small.textAlign = Paint.Align.CENTER; small.isFakeBoldText = true
                c.drawText(n.take(12), tx + lw / 2, h0 - 18f * density, small)
                small.isFakeBoldText = false
                small.textAlign = Paint.Align.LEFT
                c.drawText(fmt(sc.left), tx + 2f, h0 - 6f * density, small)
                small.textAlign = Paint.Align.RIGHT
                c.drawText(fmt(sc.right), tx + lw - 2f, h0 - 6f * density, small)
                tx += lw
            }
            small.color = android.graphics.Color.BLACK
            small.textAlign = Paint.Align.LEFT
        }
        text.color = 0xFF555555.toInt()
        c.drawText(
            if (state.datum == null) "Absolute MD (m)" else "Flattened on ${state.datum} (m below the top)",
            6f * density, h0 - 30f * density, text,
        )
    }
}

private fun drawCurve(
    c: android.graphics.Canvas,
    cv: com.reservoirgeoscience.mobile.model.Curve,
    sc: Correlation.Scale,
    ref: Double,
    top: Double,
    base: Double,
    tx: Float,
    lw: Float,
    y: (Double) -> Float,
    pxPerM: Float,
    paint: Paint,
    fill: Paint,
) {
    val d = cv.depths
    val v = cv.values
    val n = d.size
    if (n == 0) return
    val lo = ref + top - 1
    val hi = ref + base + 1
    var a = 0
    while (a < n && d[a] < lo) a++
    a = max(0, a - 1)
    val st = if (n > 1) (d[n - 1] - d[0]) / (n - 1) else 0.15
    val step = max(1, (1.0 / (st * pxPerM)).roundToInt())
    val log = sc.log && sc.left > 0 && sc.right > 0
    val l0 = if (log) ln(sc.left) else sc.left
    val l1 = if (log) ln(sc.right) else sc.right
    val col = parseColor(sc.color, Color.Black).toArgb()
    paint.color = col
    val segs = ArrayList<ArrayList<Float>>()
    var pts = ArrayList<Float>()
    var i = a
    while (i < n && d[i] <= hi) {
        val x = v[i]
        if (x.isNaN() || (log && x <= 0)) {
            if (pts.size > 2) segs += pts
            pts = ArrayList(); i += step; continue
        }
        val f = (((if (log) ln(x) else x) - l0) / (l1 - l0)).coerceIn(0.0, 1.0)
        pts += (tx + f * lw).toFloat(); pts += y(d[i] - ref)
        i += step
    }
    if (pts.size > 2) segs += pts
    for (p in segs) {
        val path = Path().apply { moveTo(p[0], p[1]); var k = 2; while (k < p.size) { lineTo(p[k], p[k + 1]); k += 2 } }
        if (sc.fill != Correlation.Fill.NONE) {
            val bx = if (sc.fill == Correlation.Fill.LEFT) tx else tx + lw
            val poly = Path(path).apply { lineTo(bx, p[p.size - 1]); lineTo(bx, p[1]); close() }
            fill.color = (col and 0x00FFFFFF) or (0x47 shl 24)
            c.drawPath(poly, fill)
        }
        c.drawPath(path, paint)
    }
}

private fun fmt(x: Double): String {
    val a = kotlin.math.abs(x)
    return when { a >= 100 -> "%.0f".format(x); a >= 10 -> "%.1f".format(x); else -> "%.2f".format(x) }
}

/* ---------------- thickness table ---------------- */

@Composable
private fun ThicknessTable(state: CorrState) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        item {
            Text(
                "Thickness between successive shown tops (MD difference), as in the Windows tops table.",
                Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall,
            )
        }
        items(state.wells, key = { it.id }) { w ->
            Column(Modifier.padding(vertical = 6.dp)) {
                Text(w.name, style = MaterialTheme.typography.titleSmall)
                val iv = Correlation.intervals(w.tops, state.tops)
                if (iv.isEmpty()) Text("No shown top in this well.", style = MaterialTheme.typography.bodySmall)
                iv.forEach { r ->
                    Row(Modifier.fillMaxWidth()) {
                        Text(r.top, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Text("%.2f m".format(r.topMd), Modifier.width(90.dp), style = MaterialTheme.typography.bodySmall)
                        Text(r.thickness?.let { "%.2f m".format(it) } ?: "–", Modifier.width(80.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
                HorizontalDivider(Modifier.padding(top = 6.dp))
            }
        }
    }
}

/* ---------------- dialogs ---------------- */

@Composable
private fun WellsDialog(state: CorrState, vm: CorrelationViewModel, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        title = { Text("Wells (order = left to right)") },
        text = {
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                items(state.order, key = { it.id }) { w ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(w.id in state.selected, { vm.toggleWell(w.id) })
                        Text(w.name, Modifier.weight(1f))
                        TextButton(onClick = { vm.move(w.id, -1) }) { Text("▲") }
                        TextButton(onClick = { vm.move(w.id, 1) }) { Text("▼") }
                    }
                }
            }
        },
    )
}

@Composable
private fun CurvesDialog(state: CorrState, vm: CorrelationViewModel, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        title = { Text("Curves") },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                if (state.curveNames.isEmpty()) Text("Select wells first.")
                state.curveNames.forEach { n ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(n in state.curves, { vm.toggleCurve(n) })
                        Text(n + if (Correlation.isCoded(n)) "  (facies blocks)" else "")
                    }
                    val sc = state.scales[n]
                    if (n in state.curves && !Correlation.isCoded(n) && sc != null) ScaleEditor(n, sc) { vm.setScale(n, it) }
                }
            }
        },
    )
}

@Composable
private fun ScaleEditor(name: String, sc: Correlation.Scale, onChange: (Correlation.Scale) -> Unit) {
    var left by remember(name, sc.left) { mutableStateOf(sc.left.toString()) }
    var right by remember(name, sc.right) { mutableStateOf(sc.right.toString()) }
    Column(Modifier.padding(start = 40.dp, bottom = 8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(left, { t -> left = t; t.toDoubleOrNull()?.let { onChange(sc.copy(left = it)) } }, Modifier.width(100.dp),
                label = { Text("Left") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            OutlinedTextField(right, { t -> right = t; t.toDoubleOrNull()?.let { onChange(sc.copy(right = it)) } }, Modifier.width(100.dp),
                label = { Text("Right") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            FilterChip(sc.log, { onChange(sc.copy(log = !sc.log)) }, { Text("Log") })
            Correlation.Fill.entries.forEach { f ->
                FilterChip(sc.fill == f, { onChange(sc.copy(fill = f)) }, { Text(when (f) { Correlation.Fill.NONE -> "No fill"; Correlation.Fill.LEFT -> "Fill left"; Correlation.Fill.RIGHT -> "Fill right" }) })
            }
        }
    }
}

@Composable
private fun TopsDialog(state: CorrState, vm: CorrelationViewModel, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        title = { Text("Tops (${state.topNames.size})") },
        text = {
            Column {
                Row {
                    TextButton(onClick = { vm.allTops(true) }) { Text("All") }
                    TextButton(onClick = { vm.allTops(false) }) { Text("None") }
                }
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(state.topNames, key = { it.name }) { t ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(t.name in state.tops, { vm.toggleTop(t.name) })
                            Text("■ ", color = parseColor(t.color, Color(0xFFCC0000)))
                            Text("${t.name}  (${t.wells} well${if (t.wells > 1) "s" else ""})")
                        }
                    }
                }
            }
        },
    )
}
