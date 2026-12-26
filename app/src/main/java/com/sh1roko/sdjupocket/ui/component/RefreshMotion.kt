package com.sh1roko.sdjupocket.ui.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState

/**
 * The gradient normal is (1, slope). Extend the draw area to enclose both transparent
 * edges at every height, so no leading or trailing rectangle cuts through the letters.
 */
internal class ShineGeometry(val height: Float, val radius: Float) {
    val slope = 0.34f
    val extent = radius * (1f + slope * slope) + height * slope / 2f + 1f
    fun center(width: Float, phase: Float): Float =
        (width + 2f * extent) * (phase / 0.82f).coerceIn(0f, 1f) - extent
}

@Composable
internal fun Modifier.busyShine(busy: Boolean): Modifier {
    val label = padding(vertical = 3.dp)
    if (!busy) return label
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if (lifecycle != Lifecycle.State.RESUMED) return label
    val sweep = rememberInfiniteTransition(label = "busy text").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1050, easing = LinearEasing)),
        label = "light position",
    )
    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            // The highlight follows the glyph height, never the length of the message.
            val beam = ShineGeometry(size.height, (size.height * 0.40f).coerceIn(7.dp.toPx(), 13.dp.toPx()))
            val delta = Offset(beam.radius, beam.radius * beam.slope)
            val middle = Offset(0f, size.height / 2f)
            val clear = Color.White.copy(alpha = 0f)
            val halo = Color.White.copy(alpha = 0.10f)
            val shoulder = Color.White.copy(alpha = 0.38f)
            val glow = Brush.linearGradient(
                0f to clear, 0.22f to halo, 0.40f to shoulder,
                0.50f to Color.White.copy(alpha = 0.74f),
                0.60f to shoulder, 0.78f to halo, 1f to clear,
                start = middle - delta, end = middle + delta,
            )
            val bounds = Size(2f * beam.extent, size.height)
            onDrawWithContent {
                drawContent()
                val x = beam.center(size.width, sweep.value)
                translate(left = x) {
                    drawRect(glow, Offset(-beam.extent, 0f), bounds, blendMode = BlendMode.SrcAtop)
                }
            }
        }
        .padding(vertical = 3.dp)
}
