package com.sh1roko.sdjupocket.ui.component.charts

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember

/** One short draw-only animation per dataset, independent of the number of points. */
@Composable
internal fun rememberChartProgress(data: List<*>): State<Float> {
    val progress = remember(data) { Animatable(if (data.isEmpty()) 1f else 0f) }
    LaunchedEffect(progress) {
        if (progress.value < 1f) progress.animateTo(1f, tween(360, easing = LinearEasing))
    }
    return progress.asState()
}

/** Stagger starts over the first 22% of the timeline, keeping a common upper bound on duration. */
internal fun chartFraction(progress: Float, index: Int = 0, count: Int = 1): Float {
    if (progress >= 1f) return 1f
    val t = if (count <= 1) progress else (progress - 0.22f * index / (count - 1)) / 0.78f
    val remaining = 1f - t.coerceIn(0f, 1f)
    return 1f - remaining * remaining * remaining
}
