package com.reservoirgeoscience.mobile.crossplot

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reservoirgeoscience.mobile.compute.Crossplot
import com.reservoirgeoscience.mobile.compute.CrossplotPreset
import com.reservoirgeoscience.mobile.welllog.parseColor
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

private val ZONE_COLORS = listOf(
    "#e6194b", "#3cb44b", "#4363d8", "#f58231", "#911eb4", "#46a8a8", "#f032e6", "#9a6324",
    "#808000", "#800000", "#000075", "#e6a800",
).map { parseColor(it, Color.Gray) }

/** Crossplot Analysis: crossplots (presets, free axes, colour, regression) and the crossplot library. */
@Composable
fun CrossplotScreen(viewModel: CrossplotViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    if (state.loading) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Crossplots") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Crossplot library") })
        }
        if (tab == 0) PlotTab(viewModel, state, Modifier.weight(1f))
        else LibraryTab(state.library, viewModel::updateLibrary, Modifier.weight(1f))
    }
}

@Composable
private fun PlotTab(viewModel: CrossplotViewModel, state: CrossplotState, modifier: Modifier) {
    val s = state.settings
    val names = listOf("") + state.curveNames
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CrossplotPreset.entries.forEach { p ->
                FilterChip(selected = false, onClick = { viewModel.applyPreset(p) }, label = { Text(p.title) })
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Picker("X", s.x, names, { it.ifEmpty { "(none)" } }) { viewModel.update(s.copy(x = it)) }
            FilterChip(selected = s.logX, onClick = { viewModel.update(s.copy(logX = !s.logX)) }, label = { Text("log X") })
            Picker("Y", s.y, names, { it.ifEmpty { "(none)" } }) { viewModel.update(s.copy(y = it)) }
            FilterChip(selected = s.logY, onClick = { viewModel.update(s.copy(logY = !s.logY)) }, label = { Text("log Y") })
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = s.reverseX, onClick = { viewModel.update(s.copy(reverseX = !s.reverseX)) }, label = { Text("reverse X") })
            FilterChip(selected = s.reverseY, onClick = { viewModel.update(s.copy(reverseY = !s.reverseY)) }, label = { Text("reverse Y") })
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Picker("Colour", s.colorMode, ColorMode.entries, { mapOf(ColorMode.NONE to "single", ColorMode.CURVE to "by curve", ColorMode.ZONE to "by zone")[it]!! }) {
                viewModel.update(s.copy(colorMode = it))
            }
            if (s.colorMode == ColorMode.CURVE) Picker("Z", s.colorCurve, names, { it.ifEmpty { "(none)" } }) { viewModel.update(s.copy(colorCurve = it)) }
            Picker("Interval", s.zone, state.zones.indices.toList(), { state.zones.getOrNull(it)?.name ?: "" }) { viewModel.update(s.copy(zone = it)) }
        }

        ScatterPlot(state, Modifier.fillMaxWidth().aspectRatio(1f).padding(vertical = 8.dp))

        val r = state.regression
        Text(
            "${state.points.size} points" + if (r.notAvailable == null)
                " · r = ${"%.3f".format(r.r)} · R² = ${"%.3f".format(r.r2)}" else " · regression N/A (${r.notAvailable})",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(r.equation(s.x, s.y, s.logX, s.logY), style = MaterialTheme.typography.bodySmall)
        Text(
            "Pairs are made by depth: each ${s.x.ifEmpty { "X" }} sample takes the nearest ${s.y.ifEmpty { "Y" }} sample within 0.5 m, as in the Windows software.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OverlayLegend(state)
        if (s.colorMode == ColorMode.ZONE) ZoneLegend(state)
    }
}

@Composable
private fun OverlayLegend(state: CrossplotState) {
    val o = state.overlay
    if (o.lines.isEmpty() && o.notes.isEmpty()) return
    Column(Modifier.padding(top = 8.dp)) {
        o.lines.forEach { l ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(width = 18.dp, height = 4.dp).background(parseColor(l.color, Color.DarkGray)))
                Text("  ${l.label}", style = MaterialTheme.typography.bodySmall)
            }
        }
        o.notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = Color(0xFF7A4A00)) }
        if (o.lines.isNotEmpty()) Text(
            "Lines from your own parameters (Crossplot library). Not a reproduction of any manufacturer chart.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ZoneLegend(state: CrossplotState) {
    val used = state.pointZones.toSet().filter { it >= 0 }.sorted()
    Column(Modifier.padding(vertical = 8.dp)) {
        used.forEach { i ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(ZONE_COLORS[i % ZONE_COLORS.size]))
                Text("  ${state.zones.getOrNull(i + 1)?.name ?: ""}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ScatterPlot(state: CrossplotState, modifier: Modifier) {
    val s = state.settings
    val pts = state.points
    val axis = MaterialTheme.colorScheme.onSurfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant
    val single = MaterialTheme.colorScheme.primary
    Canvas(modifier) {
        val left = 120f; val bottom = 90f; val right = 24f; val top = 24f
        val w = size.width - left - right
        val h = size.height - top - bottom
        if (pts.isEmpty() || w <= 0 || h <= 0) {
            drawText("No points: choose X and Y curves.", left, top + 60f, axis)
            return@Canvas
        }
        val xr = range(pts.map { it.x }, s.logX) ?: return@Canvas
        val yr = range(pts.map { it.y }, s.logY) ?: return@Canvas
        fun tx(v: Double, lg: Boolean) = if (lg) log10(v) else v
        // Screen position of a value already in plotted units (log10 on log axes), reverse applied.
        fun sx(t: Double): Float { val f = ((t - xr.first) / (xr.second - xr.first)).toFloat(); return left + (if (s.reverseX) 1 - f else f) * w }
        fun sy(t: Double): Float { val f = ((t - yr.first) / (yr.second - yr.first)).toFloat(); return top + (if (s.reverseY) f else 1 - f) * h }
        fun px(v: Double) = sx(tx(v, s.logX))
        fun py(v: Double) = sy(tx(v, s.logY))

        ticks(xr, s.logX).forEach { (t, label) ->
            val x = sx(t)
            drawLine(grid, Offset(x, top), Offset(x, top + h))
            drawText(label, x - 20f, top + h + 34f, axis)
        }
        ticks(yr, s.logY).forEach { (t, label) ->
            val y = sy(t)
            drawLine(grid, Offset(left, y), Offset(left + w, y))
            drawText(label, 8f, y + 10f, axis)
        }
        drawLine(axis, Offset(left, top + h), Offset(left + w, top + h), strokeWidth = 2f)
        drawLine(axis, Offset(left, top), Offset(left, top + h), strokeWidth = 2f)
        drawText(s.x + if (s.reverseX) " (reversed)" else "", left + w / 2 - 20f, size.height - 12f, axis)
        drawText(s.y + if (s.reverseY) " (reversed)" else "", left + 6f, top - 2f, axis)

        val zr = if (s.colorMode == ColorMode.CURVE) Crossplot.robustRange(pts.map { it.z }) else null
        val zLog = zr != null && zr.start > 0 && zr.endInclusive / zr.start > 100
        for ((i, p) in pts.withIndex()) {
            if (s.logX && p.x <= 0 || s.logY && p.y <= 0) continue
            val c = when (s.colorMode) {
                ColorMode.NONE -> single
                ColorMode.ZONE -> state.pointZones.getOrNull(i)?.takeIf { it >= 0 }?.let { ZONE_COLORS[it % ZONE_COLORS.size] } ?: Color.Gray
                ColorMode.CURVE -> if (zr == null || !p.z.isFinite()) Color.LightGray else ramp(
                    if (zLog) (log10(p.z.coerceAtLeast(1e-9)) - log10(zr.start)) / (log10(zr.endInclusive) - log10(zr.start))
                    else (p.z - zr.start) / (zr.endInclusive - zr.start)
                )
            }
            val x = px(p.x); val y = py(p.y)
            if (x in left..(left + w) && y in top..(top + h)) drawCircle(c.copy(alpha = 0.7f), 4f, Offset(x, y))
        }

        val r = state.regression
        clipRect(left, top, left + w, top + h) {
            if (r.notAvailable == null) {
                fun ly(xt: Double) = sy(r.intercept + r.slope * xt)
                drawLine(Color.Black, Offset(sx(xr.first), ly(xr.first)), Offset(sx(xr.second), ly(xr.second)), strokeWidth = 3f)
            }
            // Crossplot library lines (calculated, unvalidated), labelled every 0.10 of porosity.
            for (line in state.overlay.lines) {
                val c = parseColor(line.color, Color.DarkGray)
                val pp = line.points.filter { (!s.logX || it.x > 0) && (!s.logY || it.y > 0) }
                    .map { Triple(px(it.x), py(it.y), it.phi) }
                val effect = if (line.dash) PathEffect.dashPathEffect(floatArrayOf(14f, 10f)) else null
                pp.zipWithNext { a, b -> drawLine(c, Offset(a.first, a.second), Offset(b.first, b.second), strokeWidth = 4f, pathEffect = effect) }
                pp.filter { Math.round(it.third * 100) % 10 == 0L }.forEach {
                    drawCircle(c, 7f, Offset(it.first, it.second))
                    drawText("φ ${"%.2f".format(it.third)}", it.first + 10f, it.second - 10f, c)
                }
            }
        }
    }
}

/** Blue (low) to red (high). */
private fun ramp(t: Double): Color {
    val u = t.coerceIn(0.0, 1.0).toFloat()
    return Color(red = u, green = 0.3f * (1 - kotlin.math.abs(2 * u - 1)) + 0.2f, blue = 1 - u)
}

/** Plot range in plotted units (log10 for log axes), padded by 4 %. */
private fun range(v: List<Double>, log: Boolean): Pair<Double, Double>? {
    val r = Crossplot.robustRange(v, positiveOnly = log) ?: return null
    val a = if (log) log10(r.start) else r.start
    val b = if (log) log10(r.endInclusive) else r.endInclusive
    val pad = (b - a) * 0.04
    return (a - pad) to (b + pad)
}

/** Tick positions (in plotted units) with their labels. */
private fun ticks(r: Pair<Double, Double>, log: Boolean): List<Pair<Double, String>> {
    if (log) {
        return (ceil(r.first).toInt()..floor(r.second).toInt()).map { e -> e.toDouble() to fmt(10.0.pow(e)) }
    }
    val raw = (r.second - r.first) / 5
    val p = 10.0.pow(floor(log10(raw)))
    val step = p * when { raw / p < 1.5 -> 1.0; raw / p < 3.5 -> 2.0; raw / p < 7.5 -> 5.0; else -> 10.0 }
    val out = mutableListOf<Pair<Double, String>>()
    var t = ceil(r.first / step) * step
    while (t <= r.second) { out += t to fmt(t); t += step }
    return out
}

private fun fmt(v: Double): String = when {
    v == 0.0 -> "0"
    kotlin.math.abs(v) >= 100 -> "%.0f".format(v)
    kotlin.math.abs(v) >= 1 -> "%.1f".format(v).removeSuffix(".0")
    else -> "%.2f".format(v)
}

private fun DrawScope.drawText(text: String, x: Float, y: Float, color: Color) {
    val paint = android.graphics.Paint().apply { this.color = color.toArgb(); textSize = 30f; isAntiAlias = true }
    drawContext.canvas.nativeCanvas.drawText(text, x, y, paint)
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
