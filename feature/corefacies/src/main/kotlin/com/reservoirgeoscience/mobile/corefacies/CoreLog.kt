package com.reservoirgeoscience.mobile.corefacies

import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.core.graphics.PathParser
import com.reservoirgeoscience.mobile.model.CoreCatalog
import com.reservoirgeoscience.mobile.model.CoreDescription
import com.reservoirgeoscience.mobile.model.Top
import com.reservoirgeoscience.mobile.welllog.drawTops
import com.reservoirgeoscience.mobile.welllog.parseColor

/** Column layout of the log, in fractions of the width. */
private const val DEPTH_W = 0.16f
private const val LITH_W = 0.42f
private const val SYM_W = 0.20f
private const val FAC_W = 0.14f
// remaining 0.08: hydrocarbon shows

private const val HEADER_PX = 70f

/**
 * Sedimentological log of a core, drawn like the Windows log: lithology colour,
 * column width from grain size (top and base of each bed), structure symbols,
 * facies and hydrocarbon shows. Tap a bed to select it.
 */
@Composable
fun CoreLog(core: CoreDescription, selected: Int, pxPerCm: Float, tops: List<Top>, onTap: (Int) -> Unit, modifier: Modifier = Modifier) {
    val glyphs = remember { GlyphCache() }
    val total = core.totalCm.toFloat().coerceAtLeast(1f)
    val heightPx = HEADER_PX + total * pxPerCm + 40f
    val heightDp: Dp = with(LocalDensity.current) { heightPx.toDp() }
    val facies = remember(core) { core.faciesTable().associateBy { it.label } }
    Canvas(
        modifier.height(heightDp).pointerInput(core, pxPerCm) {
            detectTapGestures { o ->
                var y = HEADER_PX
                core.beds.forEachIndexed { i, b ->
                    val h = b.t.toFloat() * pxPerCm
                    if (o.y in y..(y + h)) { onTap(i); return@detectTapGestures }
                    y += h
                }
            }
        }
    ) {
        val w = size.width
        val x0 = w * DEPTH_W
        val lw = w * LITH_W
        val xs = x0 + lw
        val sw = w * SYM_W
        val xf = xs + sw
        val fw = w * FAC_W
        val xh = xf + fw
        val hw = w - xh
        val c = drawContext.canvas.nativeCanvas
        val text = Paint().apply { isAntiAlias = true; textSize = 26f; color = android.graphics.Color.DKGRAY }
        val small = Paint(text).apply { textSize = 20f }
        val line = Paint().apply { isAntiAlias = true; style = Paint.Style.STROKE; strokeWidth = 2f; color = android.graphics.Color.BLACK }
        val fill = Paint().apply { isAntiAlias = true; style = Paint.Style.FILL }

        // header: grain-size scale over the lithology column
        CoreCatalog.GRAIN_SCALE.forEachIndexed { i, (k, lab) ->
            val gx = x0 + (CoreCatalog.GRAIN_BY_KEY[k]!!.width.toFloat()) * lw
            c.drawLine(gx, HEADER_PX - 14f, gx, HEADER_PX, line)
            if (i % 2 == 0 || lw > 500) c.drawText(lab, gx - 8f, HEADER_PX - 38f + (i % 2) * 18f, small)
        }
        c.drawText("Depth m", 4f, 30f, small)
        c.drawText("Structures", xs + 4f, 30f, small)
        c.drawText("Facies", xf + 4f, 30f, small)
        c.drawText("HC", xh + 2f, 30f, small)

        var y = HEADER_PX
        val iv = core.intervals()
        core.beds.forEachIndexed { i, b ->
            val h = b.t.toFloat() * pxPerCm
            val (wt, wb) = b.widths()
            val ex = (wt.coerceAtLeast(0.04) * lw).toFloat()
            val eb = (wb.coerceAtLeast(0.04) * lw).toFloat()
            val shape = Path().apply { moveTo(x0, y); lineTo(x0 + ex, y); lineTo(x0 + eb, y + h); lineTo(x0, y + h); close() }

            // lithology: vertical bands in proportion to the percentages
            val parts = b.lith.filterIndexed { j, l -> l.key.isNotEmpty() && (j == 0 || l.pct > 0) }
            val sum = parts.sumOf { if (parts.size > 1) it.pct else 1 }.coerceAtLeast(1)
            c.save(); c.clipPath(shape)
            var bx = x0
            val maxW = maxOf(ex, eb)
            if (parts.isEmpty()) { fill.color = android.graphics.Color.LTGRAY; c.drawRect(x0, y, x0 + maxW, y + h, fill) }
            parts.forEach { p ->
                val pw = maxW * (if (parts.size > 1) p.pct else 1) / sum
                fill.color = parseColor(CoreCatalog.LITH_COLOR[p.key] ?: "#cccccc", Color.LightGray).toArgb()
                c.drawRect(bx, y, bx + pw, y + h, fill)
                bx += pw
            }
            c.restore()
            if (i == selected) {
                fill.color = 0x332f6db5
                c.drawRect(0f, y, w, y + h, fill)
            }
            line.strokeWidth = if (b.base == "erosive") 4f else 2f
            c.drawPath(shape, line)
            line.strokeWidth = 2f

            // depth of the bed top (and of the core base)
            if (h > 22f || i == 0) c.drawText("%.2f".format(iv[i].first), 4f, y + 22f, small)

            // structure symbols, as many as fit
            val g = (minOf(h - 4f, sw / 3.2f)).coerceAtMost(48f)
            if (g >= 14f) {
                var gx = xs + 4f
                var gy = y + 2f
                for (k in b.feat) {
                    if (gx + g > xs + sw) { gx = xs + 4f; gy += g + 2f }
                    if (gy + g > y + h) break
                    glyphs.draw(c, k, gx, gy, g)
                    gx += g + 4f
                }
            }

            // facies
            if (b.fac.isNotBlank()) {
                fill.color = parseColor(facies[b.fac.trim()]?.color ?: "#999999", Color.Gray).toArgb()
                c.drawRect(xf, y, xf + fw, y + h, fill)
                if (h > 24f) c.drawText(b.fac.trim().take(8), xf + 4f, y + 22f, text)
            }
            // hydrocarbon shows
            CoreCatalog.HC_LEVEL[b.hc]?.let { lv ->
                fill.color = android.graphics.Color.argb((lv * 255).toInt(), 90, 50, 20)
                c.drawRect(xh + 2f, y, xh + hw - 2f, y + h, fill)
            }
            y += h
        }
        c.drawText("%.2f".format(core.base), 4f, y + 22f, small)
        line.strokeWidth = 1f
        c.drawLine(xs, HEADER_PX, xs, y, line)
        c.drawLine(xf, HEADER_PX, xf, y, line)
        c.drawLine(xh, HEADER_PX, xh, y, line)
        // well tops that fall inside the core
        if (iv.isNotEmpty()) {
            val d0 = iv.first().first
            drawTops(c, tops, { d -> HEADER_PX + ((d - d0) * 100.0 * pxPerCm).toFloat() }, x0, w, HEADER_PX, y, labels = true, labelX = xs + 4f, textSize = 24f)
        }
    }
}

/** Windows symbols (16×16 SVG paths) turned into Android paths once. */
private class GlyphCache {
    private val paths = HashMap<String, List<Pair<Path, Boolean>>>()
    private val stroke = Paint().apply { isAntiAlias = true; style = Paint.Style.STROKE; strokeWidth = 1.3f; color = android.graphics.Color.BLACK }
    private val fill = Paint().apply { isAntiAlias = true; style = Paint.Style.FILL; color = android.graphics.Color.BLACK }

    fun draw(c: android.graphics.Canvas, key: String, x: Float, y: Float, size: Float) {
        val list = paths.getOrPut(key) {
            CoreCatalog.GLYPHS[key]?.mapNotNull { d ->
                val filled = d.startsWith("*")
                runCatching { PathParser.createPathFromPathData(d.removePrefix("*")) }.getOrNull()?.let { it to filled }
            } ?: emptyList()
        }
        if (list.isEmpty()) return
        val m = Matrix().apply { setScale(size / 16f, size / 16f); postTranslate(x, y) }
        stroke.strokeWidth = 2f * 16f / size
        c.save(); c.concat(m)
        list.forEach { (p, f) -> c.drawPath(p, if (f) fill else stroke) }
        c.restore()
    }
}
