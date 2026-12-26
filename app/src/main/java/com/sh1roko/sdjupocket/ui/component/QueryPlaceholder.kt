package com.sh1roko.sdjupocket.ui.component

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** A single pulse drives the placeholder lines. No list recomposition on animation frames. */
@Composable
internal fun QueryPlaceholder(message: String, modifier: Modifier = Modifier, rows: Int = 1) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val pulse = if (lifecycle == Lifecycle.State.RESUMED) {
        rememberInfiniteTransition(label = "query").animateFloat(
            initialValue = 0.38f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(760), RepeatMode.Reverse),
            label = "query pulse",
        )
    } else null
    val colors = MiuixTheme.colorScheme
    Column(
        modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
        },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        repeat(rows) { index ->
            AppCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                if (index == 0) {
                    Text(message, Modifier.busyShine(true), style = MiuixTheme.textStyles.footnote1, color = colors.primary)
                    Spacer(Modifier.height(8.dp))
                }
                Column(Modifier.graphicsLayer { alpha = pulse?.value ?: 0.65f }) {
                    if (index > 0) {
                        Spacer(Modifier.fillMaxWidth(if (index % 2 == 0) 0.52f else 0.38f).height(13.dp)
                            .background(colors.onSurface.copy(alpha = 0.14f), CircleShape))
                        Spacer(Modifier.height(12.dp))
                    }
                    Spacer(Modifier.fillMaxWidth(if (index % 2 == 0) 0.72f else 0.62f).height(10.dp)
                        .background(colors.onSurface.copy(alpha = 0.09f), CircleShape))
                }
            }
        }
    }
}
