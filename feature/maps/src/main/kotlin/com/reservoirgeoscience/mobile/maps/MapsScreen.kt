package com.reservoirgeoscience.mobile.maps

import android.graphics.DashPathEffect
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reservoirgeoscience.mobile.compute.MapGrid
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow

/**
 * Geological Maps: well base map and indicative IDW maps of top depths,
 * thicknesses or curve means, drawn as the Windows "Geoscience Intelligence"
 * map (hull + 12 %, blue→red scale, leave-one-out check).
 */
@Composable
fun MapsScreen(vm: MapsViewModel, modifier: Modifier = Modifier) {
    val state by vm.state.collectAsStateWithLifecycle()
    if (state.loading) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val p = state.property
    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Picker("Map", p, MapProperty.entries, { it.label }, vm::setProperty)
            if (p != MapProperty.WELLS) Picker("Top", state.topA, state.topNames.map { it.name }, { it ?: "–" }) { it?.let(vm::setTopA) }
            if (p.needsTopB) Picker("Base", state.topB, state.topNames.map { it.name }, { it ?: "–" }) { it?.let(vm::setTopB) }
            if (p.needsCurve) Picker("Curve", state.curve, state.curveNames, { it ?: "–" }) { it?.let(vm::setCurve) }
            if (p != MapProperty.WELLS) {
                Text("IDW power ${"%.1f".format(state.power)}")
                TextButton(onClick = { vm.setPower(state.power - 0.5) }) { Text("−") }
                TextButton(onClick = { vm.setPower(state.power + 0.5) }) { Text("+") }
            }
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        val r = state.result ?: return@Column
        val n = r.wells.count { it.p != null && it.value != null }
        if (p != MapProperty.WELLS) Text(
            "INDICATIVE ONLY: $n well(s) with a value. Inverse-distance interpolation between the wells, no geological model and no uncertainty. Nothing is drawn outside the hull of the wells enlarged by 12 %.",
            Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, color = Color(0xFF8A2A00),
        )
        if (r.mixed) Text("Some wells have X/Y and others only latitude/longitude: the map is not reliable.", Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, color = Color(0xFF8A2A00))
        if (r.frame == null) { Text("No well has coordinates (X/Y or latitude/longitude).", Modifier.padding(16.dp)); return@Column }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            MapCanvas(r, p != MapProperty.WELLS, Modifier.fillMaxWidth().height(480.dp))
            val l = r.loo
            if (l != null) Text(
                "Leave-one-out check: IDW error ${fmt(l.rmseIdw)} vs ${fmt(l.rmseMean)} with the mean of the other wells → skill ${"%.2f".format(l.skill)}. " +
                    if (l.skill > 0.3) "The interpolation does better than the mean, but with few wells this is not proof of a spatial trend."
                    else "The interpolation does not beat the simple mean: no usable spatial trend for this property.",
                Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall,
            ) else if (p != MapProperty.WELLS) Text("Leave-one-out check needs at least 4 wells with a value.", Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()
            r.wells.sortedBy { it.name }.forEach { w ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp)) {
                    Text(w.name, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                    Text(
                        when {
                            w.p == null -> "no coordinates"
                            p == MapProperty.WELLS -> "X ${"%.3f".format(w.p.x)} km · Y ${"%.3f".format(w.p.y)} km"
                            w.value != null -> fmt(w.value)
                            else -> w.why ?: "no value"
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
internal fun MapCanvas(r: MapResult, valued: Boolean, modifier: Modifier, pies: Map<Long, Pie>? = null) {
    val density = LocalDensity.current.density
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(r.frame) { zoom = 1f; pan = Offset.Zero }
    val f = r.frame!!
    Canvas(
        modifier.background(Color.White).pointerInput(Unit) {
            detectTransformGestures { c, dp, z, _ ->
                val nz = (zoom * z).coerceIn(0.5f, 20f)
                pan = (pan - c) * (nz / zoom) + c + dp
                zoom = nz
            }
        }
    ) {
        val c = drawContext.canvas.nativeCanvas
        val m = 24f * density
        val legendW = if (!valued) 0f else 60f * density
        val sc0 = min((size.width - 2 * m - legendW) / (f.x1 - f.x0), (size.height - 2 * m) / (f.y1 - f.y0)).toFloat()
        val sc = sc0 * zoom
        fun px(x: Double) = (m + (x - f.x0) * sc).toFloat() + pan.x
        fun py(y: Double) = (m + (f.y1 - y) * sc).toFloat() + pan.y
        val v0 = r.vmin
        val rg = (r.vmax - r.vmin).takeIf { it > 0 } ?: 1.0
        val fill = Paint().apply { style = Paint.Style.FILL }
        val stroke = Paint().apply { isAntiAlias = true; style = Paint.Style.STROKE; strokeWidth = 1.4f * density; color = 0xFF111111.toInt() }
        // frame and km grid
        val grid = Paint().apply { color = 0xFFE3E3E3.toInt(); strokeWidth = 1f }
        val small = Paint().apply { isAntiAlias = true; textSize = 9f * density; color = 0xFF777777.toInt() }
        val gs = MapGrid.scaleBarKm(f.span)
        var gx = kotlin.math.ceil(f.x0 / gs) * gs
        while (gx <= f.x1) { c.drawLine(px(gx), py(f.y1), px(gx), py(f.y0), grid); c.drawText("%.0f".format(gx), px(gx) + 2, py(f.y0) - 2, small); gx += gs }
        var gy = kotlin.math.ceil(f.y0 / gs) * gs
        while (gy <= f.y1) { c.drawLine(px(f.x0), py(gy), px(f.x1), py(gy), grid); c.drawText("%.0f".format(gy), px(f.x0) + 2, py(gy) - 2, small); gy += gs }
        // interpolated field
        r.grid?.let { g ->
            for (i in 0 until g.n) for (j in 0 until g.n) {
                val v = g.values[i + g.n * j] ?: continue
                val cx = g.x0 + (i + .5) * g.dx
                val cy = g.y0 + (j + .5) * g.dy
                fill.color = (MapGrid.color((v - v0) / rg) and 0x00FFFFFF) or (0x8C shl 24)
                c.drawRect(px(cx - g.dx / 2), py(cy + g.dy / 2), px(cx + g.dx / 2) + 0.6f, py(cy - g.dy / 2) + 0.6f, fill)
            }
            val pts = r.wells.filter { it.p != null && it.value != null }.map { it.p!! }
            val hb = MapGrid.enlarge(MapGrid.hull(pts))
            if (hb.size >= 3) {
                val path = Path().apply { moveTo(px(hb[0].x), py(hb[0].y)); hb.drop(1).forEach { lineTo(px(it.x), py(it.y)) }; close() }
                c.drawPath(path, Paint().apply { isAntiAlias = true; style = Paint.Style.STROKE; color = 0xFF999999.toInt(); strokeWidth = density; pathEffect = DashPathEffect(floatArrayOf(4 * density, 3 * density), 0f) })
            }
        }
        // watermark
        if (valued) {
            val wm = Paint().apply { isAntiAlias = true; textSize = 30f * density; color = 0x21C62828; isFakeBoldText = true; textAlign = Paint.Align.CENTER }
            c.save(); c.rotate(-18f, size.width / 2, size.height / 2)
            c.drawText("INDICATIVE · n = ${r.wells.count { it.p != null && it.value != null }}", size.width / 2, size.height / 2, wm)
            c.restore()
        }
        // wells
        val label = Paint().apply { isAntiAlias = true; textSize = 11f * density; isFakeBoldText = true; color = 0xFF111111.toInt() }
        val halo = Paint(label).apply { style = Paint.Style.STROKE; strokeWidth = 3f * density; color = android.graphics.Color.WHITE }
        for (w in r.wells) {
            val p = w.p ?: continue
            val x = px(p.x); val y = py(p.y)
            val pie = pies?.get(w.id)
            if (pies != null) {
                if (pie != null) {
                    val rr = 16f * density
                    val ov = android.graphics.RectF(x - rr, y - rr, x + rr, y + rr)
                    var a0 = -90f
                    val ps = Paint().apply { isAntiAlias = true; style = Paint.Style.FILL }
                    val ln = Paint().apply { isAntiAlias = true; style = Paint.Style.STROKE; strokeWidth = 0.6f * density; color = 0xFF111111.toInt() }
                    for ((col, fr) in pie.parts) {
                        val sw = (360 * fr).toFloat()
                        ps.color = col
                        c.drawArc(ov, a0, sw, true, ps)
                        if (pie.parts.size > 1) c.drawArc(ov, a0, sw, true, ln)
                        a0 += sw
                    }
                    c.drawCircle(x, y, rr, stroke)
                } else {
                    fill.color = 0xFFDDDDDD.toInt(); c.drawCircle(x, y, 7f * density, fill); c.drawCircle(x, y, 7f * density, stroke)
                }
                val t = w.name + if (pie == null) " · none" else ""
                c.drawText(t, x + 20f * density, y - 8f * density, halo)
                c.drawText(t, x + 20f * density, y - 8f * density, label)
                continue
            }
            val has = w.value != null && valued
            fill.color = if (has) MapGrid.color(((if (r.logScale) kotlin.math.log10(w.value!!) else w.value!!) - v0) / rg)
            else if (!valued) 0xFF5AA9E6.toInt() else 0xFFDDDDDD.toInt()
            c.drawCircle(x, y, 6f * density, fill)
            c.drawCircle(x, y, 6f * density, stroke)
            val t = w.name + if (!valued) "" else " · " + (w.value?.let { fmt(it) } ?: "no value")
            c.drawText(t, x + 9f * density, y - 5f * density, halo)
            c.drawText(t, x + 9f * density, y - 5f * density, label)
        }
        // scale bar and north
        val sb = MapGrid.scaleBarKm(f.span / zoom)
        val bar = Paint().apply { strokeWidth = 2f * density; color = 0xFF111111.toInt() }
        val txt = Paint().apply { isAntiAlias = true; textSize = 11f * density; color = 0xFF111111.toInt() }
        val bx = m; val by = size.height - 10f * density
        c.drawLine(bx, by, bx + (sb * sc).toFloat(), by, bar)
        c.drawText("${if (sb >= 1) "%.0f".format(sb) else sb.toString()} km", bx + (sb * sc).toFloat() + 6f * density, by + 4f * density, txt)
        txt.isFakeBoldText = true; txt.textSize = 14f * density; txt.textAlign = Paint.Align.CENTER
        c.drawText("N↑", size.width - 20f * density, 22f * density, txt)
        // colour bar
        if (valued && r.wells.any { it.value != null }) {
            val lx = size.width - legendW + 14f * density
            val ly0 = 40f * density; val ly1 = size.height - 40f * density
            val steps = 40
            for (k in 0 until steps) {
                fill.color = MapGrid.color(1 - k.toDouble() / steps)
                c.drawRect(lx, ly0 + (ly1 - ly0) * k / steps, lx + 14f * density, ly0 + (ly1 - ly0) * (k + 1) / steps + 1, fill)
            }
            val lt = Paint().apply { isAntiAlias = true; textSize = 9f * density; color = 0xFF111111.toInt() }
            fun inv(v: Double) = if (r.logScale) 10.0.pow(v) else v
            c.drawText(fmt(inv(r.vmax)), lx - 4f * density, ly0 - 6f * density, lt)
            c.drawText(fmt(inv(r.vmin)), lx - 4f * density, ly1 + 14f * density, lt)
        }
    }
}

@Composable
internal fun <T> Picker(label: String, value: T, options: List<T>, text: (T) -> String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text("$label: ${text(value)}", maxLines = 1) }
        DropdownMenu(open, { open = false }) {
            options.forEach { o -> DropdownMenuItem(text = { Text(text(o)) }, onClick = { open = false; onPick(o) }) }
        }
    }
}

internal fun fmt(v: Double): String = when {
    abs(v) >= 1000 -> "%.0f".format(v)
    abs(v) >= 100 -> "%.1f".format(v)
    abs(v) >= 1 -> "%.2f".format(v)
    else -> "%.3g".format(v)
}
