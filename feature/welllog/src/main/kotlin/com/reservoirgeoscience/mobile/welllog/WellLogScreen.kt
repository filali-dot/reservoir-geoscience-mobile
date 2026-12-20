package com.reservoirgeoscience.mobile.welllog

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** Well Log Viewer: depth track + curve tracks, pinch to zoom and drag to scroll in depth. */
@Composable
fun WellLogScreen(viewModel: WellLogViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    when {
        state.loading -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        state.error != null -> Text("Error: ${state.error}", modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
        state.well == null -> Text("Well not found.", modifier.padding(16.dp))
        else -> {
            val well = state.well!!
            val window = state.window
            Column(modifier.fillMaxSize()) {
                Text(
                    "${well.name}   ${"%.1f".format(window.top)} – ${"%.1f".format(window.base)} m MD",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(8.dp),
                )
                Row(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTransformGestures { centroid, pan, zoom, _ ->
                                val s = viewModel.state.value.window
                                val h = size.height.toDouble().coerceAtLeast(1.0)
                                if (zoom != 1f) viewModel.zoom(1.0 / zoom, s.top + centroid.y / h * s.span)
                                if (pan.y != 0f) viewModel.scroll(-pan.y / h * s.span)
                            }
                        }
                ) {
                    DepthTrack(window, Modifier.width(48.dp).fillMaxHeight())
                    if (well.tops.isNotEmpty()) TopsTrack(well.tops, window)
                    Row(Modifier.fillMaxHeight().horizontalScroll(rememberScrollState())) {
                        state.tracks.forEach { t ->
                            val styles = t.curves.mapNotNull { tc ->
                                val c = well.curve(tc.name) ?: return@mapNotNull null
                                val r = c.valueRange()
                                CurveStyle(
                                    c,
                                    tc.min ?: r?.start ?: 0.0,
                                    tc.max ?: r?.endInclusive ?: 1.0,
                                    tc.logarithmic,
                                    parseColor(tc.color, Color(0xFF1F4E79)),
                                )
                            }
                            if (styles.isNotEmpty()) LogTrack(t.title, styles, well.tops, window, (t.width ?: 140).coerceIn(90, 200).dp)
                        }
                    }
                }
            }
        }
    }
}

/** Depth scale in metres, aligned with the log tracks (56 dp header). */
@Composable
fun DepthTrack(window: DepthWindow, modifier: Modifier) {
    val textColor = MaterialTheme.colorScheme.onSurface
    Column(modifier) {
        Box(Modifier.height(56.dp))
        Canvas(Modifier.fillMaxSize()) {
            val step = niceStep(window.span / 8)
            val paint = android.graphics.Paint().apply {
                color = android.graphics.Color.argb(
                    (textColor.alpha * 255).toInt(), (textColor.red * 255).toInt(),
                    (textColor.green * 255).toInt(), (textColor.blue * 255).toInt(),
                )
                textSize = 28f
                isAntiAlias = true
            }
            var d = ceil(window.top / step) * step
            while (d <= window.base) {
                val y = ((d - window.top) / window.span * size.height).toFloat()
                drawContext.canvas.nativeCanvas.drawText("%.0f".format(d), 4f, y + 10f, paint)
                d += step
            }
        }
    }
}

private fun niceStep(raw: Double): Double {
    if (raw <= 0) return 1.0
    val p = 10.0.pow(floor(log10(raw)))
    val m = raw / p
    return p * when { m < 1.5 -> 1.0; m < 3.5 -> 2.0; m < 7.5 -> 5.0; else -> 10.0 }
}
