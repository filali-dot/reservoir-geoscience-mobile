package com.reservoirgeoscience.mobile.welllog

import android.graphics.DashPathEffect
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.reservoirgeoscience.mobile.model.Top

/** Colour of a top: its own colour from the Windows export, else dark grey. */
fun topColor(t: Top): Int = parseColor(t.color, Color(0xFF555555)).toArgb()

/**
 * Draws the tops on a native canvas: a dashed line from [x0] to [x1] and, if
 * [labels], the top name written just above the line at [labelX], in the top
 * colour. Labels that would overlap the previous one are moved down a little.
 */
fun drawTops(
    c: android.graphics.Canvas,
    tops: List<Top>,
    y: (Double) -> Float,
    x0: Float,
    x1: Float,
    yMin: Float,
    yMax: Float,
    labels: Boolean = true,
    labelX: Float = x0 + 4f,
    textSize: Float = 22f,
) {
    val line = Paint().apply {
        isAntiAlias = true; style = Paint.Style.STROKE; strokeWidth = 2.5f
        pathEffect = DashPathEffect(floatArrayOf(12f, 7f), 0f)
    }
    val text = Paint().apply { isAntiAlias = true; this.textSize = textSize; isFakeBoldText = true }
    val halo = Paint(text).apply { style = Paint.Style.STROKE; strokeWidth = 5f; color = android.graphics.Color.WHITE }
    var lastLabel = -1e9f
    for (t in tops.sortedBy { it.depth }) {
        val yy = y(t.depth)
        if (yy < yMin || yy > yMax) continue
        val col = topColor(t)
        line.color = col
        c.drawLine(x0, yy, x1, yy, line)
        if (labels) {
            val ly = maxOf(yy - 4f, lastLabel + textSize + 2f).coerceAtLeast(yMin + textSize)
            text.color = col
            c.drawText(t.name, labelX, ly, halo)
            c.drawText(t.name, labelX, ly, text)
            lastLabel = ly
        }
    }
}

/** Narrow track with the top names at their depth, aligned with [LogTrack] (56 dp header). */
@Composable
fun TopsTrack(tops: List<Top>, window: DepthWindow, width: Dp = 84.dp, modifier: Modifier = Modifier) {
    Column(modifier.width(width).fillMaxHeight()) {
        Box(Modifier.height(56.dp).padding(horizontal = 4.dp)) {
            Text("TOPS", style = MaterialTheme.typography.labelMedium)
        }
        Canvas(Modifier.fillMaxSize()) {
            if (window.span <= 0) return@Canvas
            drawTops(
                drawContext.canvas.nativeCanvas, tops,
                { d -> ((d - window.top) / window.span * size.height).toFloat() },
                0f, size.width, 0f, size.height, labels = true, textSize = 22f,
            )
        }
    }
}
