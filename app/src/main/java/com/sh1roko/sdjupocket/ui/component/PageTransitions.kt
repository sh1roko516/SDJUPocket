package com.sh1roko.sdjupocket.ui.component

import android.animation.ValueAnimator
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch

// Reserve the last part of the animation for the fade after the user lifts their finger.
private const val BackPreviewLimit = 0.65f

@Composable
internal fun <T> AnimatedDetailPage(
    target: T,
    isDetail: (T) -> Boolean,
    label: String,
    modifier: Modifier = Modifier,
    contentKey: (T) -> Any? = { it },
    previousPage: (() -> T)? = null,
    predictiveBackEnabled: Boolean = true,
    onBack: (() -> Unit)? = null,
    content: @Composable (T) -> Unit,
) {
    val state = remember { SeekableTransitionState(target) }
    val transition = rememberTransition(state, label)
    val scope = rememberCoroutineScope()
    var previewing by remember { mutableStateOf(false) }
    var committed by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var restoreJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(target) {
        restoreJob?.cancel()
        if (committed) state.snapTo(target) else state.animateTo(target)
        committed = false
        previewing = false
        progress = 0f
    }

    PredictiveBackHandler(
        enabled = onBack != null && previousPage != null && predictiveBackEnabled && isDetail(target) && !committed,
    ) { events ->
        val pop = onBack ?: return@PredictiveBackHandler
        val resolvePrevious = previousPage ?: return@PredictiveBackHandler
        val previous = resolvePrevious()
        restoreJob?.cancelAndJoin()
        restoreJob = null
        if (!ValueAnimator.areAnimatorsEnabled()) {
            state.snapTo(target)
            previewing = false
            progress = 0f
            events.collect { }
            pop()
            return@PredictiveBackHandler
        }
        // A new gesture can start while the previous cancellation is still settling.
        // Continue from the visible position instead of jumping back to the start.
        val initialProgress = if (previewing) progress else 0f
        try {
            events.collect { event ->
                if (!previewing) {
                    state.snapTo(target)
                    previewing = true
                    state.seekTo(0.001f, previous)
                }
                val gestureProgress = event.progress.coerceIn(0f, 1f)
                progress = initialProgress + (BackPreviewLimit - initialProgress) * gestureProgress
            }
            if (previewing) {
                Animatable(progress).animateTo(1f, tween(280, easing = FastOutSlowInEasing)) {
                    progress = value
                }
                committed = true
            }
            pop()
        } catch (cancelled: CancellationException) {
            if (previewing) {
                restoreJob = scope.launch {
                    Animatable(progress).animateTo(0f, spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)) {
                        progress = value.coerceIn(0f, 1f)
                    }
                    state.snapTo(target)
                    previewing = false
                }
            }
            throw cancelled
        }
    }

    transition.AnimatedContent(
        modifier = modifier.fillMaxSize().clipToBounds(),
        transitionSpec = {
            if (previewing && !isDetail(targetState)) {
                // Keep both pages composed; the finger drives the outgoing layer directly.
                (fadeIn(initialAlpha = 1f) togetherWith fadeOut(targetAlpha = 1f)).apply {
                    targetContentZIndex = -1f
                }
            } else {
                slideDetail(forward = isDetail(targetState))
            }
        },
        contentKey = contentKey,
    ) { page ->
        val isCurrent = contentKey(page) == contentKey(target)
        val detail = isDetail(page)
        Box(
            Modifier.fillMaxSize().pageInteraction(isCurrent && !previewing)
                .backPreviewLayer { if (detail && previewing) progress else 0f },
        ) {
            CardWallpaper(visible = previewing || transition.isRunning || state.currentState != target) {
                content(page)
            }
        }
    }
}

private fun Modifier.backPreviewLayer(progress: () -> Float): Modifier = graphicsLayer {
    val amount = progress()
    scaleX = 1f - 0.16f * amount
    scaleY = scaleX
    alpha = 1f - amount * amount * amount
    if (amount > 0f) compositingStrategy = CompositingStrategy.Offscreen
}.drawWithCache {
    val stops = arrayOf(0f to Color.Transparent, 0.36f to Color.Black.copy(alpha = 0.3f), 1f to Color.Black)
    val horizontal = Brush.horizontalGradient(*stops, endX = 1f)
    val vertical = Brush.verticalGradient(*stops, endY = 1f)
    val maxFeather = minOf(36.dp.toPx(), size.minDimension / 2f)
    onDrawWithContent {
        drawContent()
        val feather = maxFeather * progress()
        if (feather >= 0.5f) {
            // Mask only the shrinking page. The already-drawn page beneath shows through the edges.
            val side = Size(1f, size.height)
            val end = Size(size.width, 1f)
            scale(feather, 1f, Offset.Zero) {
                drawRect(horizontal, size = side, blendMode = BlendMode.DstIn)
            }
            translate(left = size.width) {
                scale(-feather, 1f, Offset.Zero) {
                    drawRect(horizontal, size = side, blendMode = BlendMode.DstIn)
                }
            }
            scale(1f, feather, Offset.Zero) {
                drawRect(vertical, size = end, blendMode = BlendMode.DstIn)
            }
            translate(top = size.height) {
                scale(1f, -feather, Offset.Zero) {
                    drawRect(vertical, size = end, blendMode = BlendMode.DstIn)
                }
            }
        }
    }
}

internal fun AnimatedContentTransitionScope<*>.slideBetweenTabs(forward: Boolean): ContentTransform {
    val direction = if (forward) SlideDirection.Start else SlideDirection.End
    val motion = tween<IntOffset>(durationMillis = 280, easing = FastOutSlowInEasing)
    return slideIntoContainer(direction, motion) togetherWith slideOutOfContainer(direction, motion)
}

private fun AnimatedContentTransitionScope<*>.slideDetail(forward: Boolean): ContentTransform {
    val direction = if (forward) SlideDirection.Start else SlideDirection.End
    val motion = tween<IntOffset>(durationMillis = 320, easing = FastOutSlowInEasing)
    val enter = slideIntoContainer(direction, motion) { if (forward) it else it / 5 }
    val exit = slideOutOfContainer(direction, motion) { if (forward) it / 5 else it }
    return (enter togetherWith exit).apply { targetContentZIndex = if (forward) 1f else 0f }
}

internal fun Modifier.pageInteraction(active: Boolean): Modifier = if (active) this else {
    semantics { hideFromAccessibility() }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
    }
}
