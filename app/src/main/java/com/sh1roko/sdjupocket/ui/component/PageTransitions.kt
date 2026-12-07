package com.sh1roko.sdjupocket.ui.component

import android.animation.ValueAnimator
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch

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
    val view = LocalView.current
    val motion = remember(view) { BackPreviewMotion(view) }
    val defaultExit = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else -1f
    var previewing by remember { mutableStateOf(false) }
    var committed by remember { mutableStateOf(false) }
    var restoreJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(target) {
        restoreJob?.cancel()
        if (committed) state.snapTo(target) else state.animateTo(target)
        committed = false
        previewing = false
        motion.reset()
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
            motion.reset()
            events.collect { }
            pop()
            return@PredictiveBackHandler
        }
        suspend fun preparePreview() {
            if (previewing && state.targetState == previous) return
            if (state.currentState != target || state.targetState != target) state.snapTo(target)
            previewing = true
            state.seekTo(0.001f, previous)
        }
        var direction = 0f
        try {
            events.collect { event ->
                val inward = event.inwardDirection
                if (inward == 0f) return@collect
                if (direction == 0f) motion.begin(event)
                direction = inward
                preparePreview()
                motion.drag(event)
            }
            // Buttons and firmware that deliver only a committed back still use the same exit.
            preparePreview()
            motion.exit(if (direction == 0f) defaultExit else direction)
            committed = true
            pop()
        } catch (cancelled: CancellationException) {
            if (previewing) {
                restoreJob = scope.launch {
                    motion.restore()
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
                .then(if (detail && previewing) motion.layer else Modifier),
        ) {
            CardWallpaper(
                visible = previewing || transition.isRunning || state.currentState != target,
                reuseParentBackdrop = previewing && !detail,
            ) {
                content(page)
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
