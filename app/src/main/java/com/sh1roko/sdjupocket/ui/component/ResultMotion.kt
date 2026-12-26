package com.sh1roko.sdjupocket.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlin.math.PI
import kotlin.math.cos
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Only draw the incoming result. Never keep a previous code, control or WebView alive for an exit. */
@Composable
internal fun Modifier.resultEntrance(key: Any? = Unit, rise: Dp = 6.dp): Modifier {
    var finished by remember(key) { mutableStateOf(false) }
    if (finished) return this
    val progress = remember(key) { Animatable(0f) }
    LaunchedEffect(progress) {
        progress.animateTo(1f, tween(215))
        finished = true
    }
    return graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * rise.toPx()
    }
}

/** An inline progress indicator for places where a full skeleton card would disrupt the layout. */
@Composable
internal fun LoadingHint(message: String, modifier: Modifier = Modifier) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val phase = if (lifecycle == Lifecycle.State.RESUMED) {
        rememberInfiniteTransition(label = "loading dots").animateFloat(
            0f, 1f, infiniteRepeatable(tween(1050, easing = LinearEasing)), label = "wave",
        )
    } else null
    val color = MiuixTheme.colorScheme.primary
    Row(
        modifier.semantics(mergeDescendants = true) { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Canvas(Modifier.size(24.dp, 16.dp)) {
            repeat(3) { i ->
                val wave = (1f - cos((phase?.value ?: 0f) * 2 * PI - i * 1.25).toFloat()) / 2f
                drawCircle(color.copy(alpha = 0.35f + 0.65f * wave), 2.25.dp.toPx(),
                    Offset((4 + 8 * i).dp.toPx(), center.y + (0.5f - wave) * 4.dp.toPx()))
            }
        }
        Text(message, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

@Composable
internal fun BusyButtonText(busy: Boolean, idle: String, working: String) {
    val label = if (busy) working else idle
    AnimatedReading(label) { Text(it, Modifier.busyShine(busy && it == label)) }
}
