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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Keep the hit target and label fixed. Only the small text layer redraws during a request. */
@Composable
internal fun Modifier.busyShine(busy: Boolean, description: String = "正在刷新"): Modifier {
    val label = padding(vertical = 3.dp)
    if (!busy) return label
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if (lifecycle != Lifecycle.State.RESUMED) return label
    val sweep = rememberInfiniteTransition(label = "busy text").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1150, easing = LinearEasing)),
        label = "light position",
    )
    val accent = MiuixTheme.colorScheme.primary
    return semantics { stateDescription = description }
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val beam = size.width * 0.78f
            val glow = Brush.linearGradient(
                listOf(Color.White.copy(alpha = 0f), Color.White.copy(alpha = 0.86f), Color.White.copy(alpha = 0f)),
                start = Offset(0f, size.height), end = Offset(beam, 0f),
            )
            val thickness = 1.5.dp.toPx()
            val radius = CornerRadius(thickness)
            val track = Size(size.width, thickness)
            val y = size.height - thickness
            onDrawWithContent {
                drawContent()
                val t = (sweep.value / 0.84f).coerceAtMost(1f)
                translate(left = (size.width + beam) * t - beam) {
                    drawRect(glow, size = Size(beam, size.height), blendMode = BlendMode.SrcAtop)
                }
                // The track also distinguishes busy from idle when animations are disabled.
                drawRoundRect(accent.copy(alpha = 0.25f), Offset(0f, y), track, radius)
                val head = (t * 1.5f).coerceAtMost(1f)
                val tail = (t * 1.5f - 0.5f).coerceAtLeast(0f)
                drawRoundRect(accent, Offset(tail * size.width, y), Size((head - tail) * size.width, thickness), radius)
            }
        }
        .padding(vertical = 3.dp)
}
