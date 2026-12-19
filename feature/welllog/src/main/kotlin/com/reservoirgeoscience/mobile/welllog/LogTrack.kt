package com.reservoirgeoscience.mobile.welllog

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reservoirgeoscience.mobile.compute.Decimation
import com.reservoirgeoscience.mobile.model.Curve
import com.reservoirgeoscience.mobile.model.Top
import kotlin.math.log10

/** How one curve is drawn in a track. */
data class CurveStyle(
    val curve: Curve,
    val min: Double,
    val max: Double,
    val logarithmic: Boolean,
    val color: Color,
)

/** Visible depth window, top < base, in metres. */
data class DepthWindow(val top: Double, val base: Double) {
    val span: Double get() = base - top
}

fun parseColor(hex: String?, fallback: Color): Color = try {
    if (hex.isNullOrBlank()) fallback else Color(android.graphics.Color.parseColor(hex))
} catch (e: IllegalArgumentException) {
    fallback
}

/**
 * A log track drawn on a Canvas: header with the curve names and scales, then
 * the curves decimated to one min/max segment per pixel row, plus the tops.
 */
@Composable
fun LogTrack(
    title: String,
    styles: List<CurveStyle>,
    tops: List<Top>,
    window: DepthWindow,
    width: Dp,
    modifier: Modifier = Modifier,
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    Column(modifier.width(width).fillMaxHeight()) {
        Column(Modifier.height(56.dp).padding(horizontal = 4.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            styles.take(3).forEach { s ->
                Text(
                    "${s.curve.name} ${fmt(s.min)}–${fmt(s.max)} ${s.curve.unit}",
                    color = s.color, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Canvas(Modifier.width(width).fillMaxHeight()) {
            val h = size.height
            val w = size.width
            if (h <= 0f || window.span <= 0) return@Canvas
            fun y(d: Double) = ((d - window.top) / window.span * h).toFloat()

            for (i in 1..3) drawLine(gridColor, Offset(w * i / 4, 0f), Offset(w * i / 4, h), strokeWidth = 1f)
            drawLine(gridColor, Offset(0f, 0f), Offset(0f, h), strokeWidth = 1f)

            val bins = h.toInt().coerceAtLeast(1)
            for (s in styles) {
                val lo = if (s.logarithmic) log10(s.min.coerceAtLeast(1e-6)) else s.min
                val hi = if (s.logarithmic) log10(s.max.coerceAtLeast(1e-6)) else s.max
                val span = if (hi == lo) 1.0 else hi - lo
                fun x(v: Double): Float {
                    val t = if (s.logarithmic) log10(v.coerceAtLeast(1e-6)) else v
                    return (((t - lo) / span).coerceIn(0.0, 1.0) * w).toFloat()
                }
                var prev: Offset? = null
                for (b in Decimation.minMax(s.curve, window.top, window.base, bins)) {
                    val yy = y(b.depth)
                    val a = Offset(x(b.min), yy)
                    val c = Offset(x(b.max), yy)
                    prev?.let { drawLine(s.color, it, a, strokeWidth = 1.5f) }
                    if (a != c) drawLine(s.color, a, c, strokeWidth = 1.5f)
                    prev = c
                }
            }
            for (t in tops) {
                if (t.depth < window.top || t.depth > window.base) continue
                val yy = y(t.depth)
                drawLine(
                    parseColor(t.color, Color.Gray), Offset(0f, yy), Offset(w, yy), strokeWidth = 1.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
                )
            }
        }
    }
}

private fun fmt(v: Double): String = if (v == v.toLong().toDouble()) v.toLong().toString() else "%.2f".format(v)
