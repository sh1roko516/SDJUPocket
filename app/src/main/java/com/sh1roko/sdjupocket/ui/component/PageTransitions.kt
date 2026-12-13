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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.snapshotFlow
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import top.yukonga.miuix.kmp.nav.gesture.navSwipeDismiss
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection

// A nested screen (including PIN entry) must own back before its enclosing detail.
private val LocalChildDetail = compositionLocalOf<MutableState<Boolean>?> { null }

@Composable
internal fun <T> AnimatedDetailPage(
    target: T,
    isDetail: (T) -> Boolean,
    label: String,
    modifier: Modifier = Modifier,
    contentKey: (T) -> Any? = { it },
    previousPage: (() -> T)? = null,
    active: Boolean = true,
    onBack: (() -> Unit)? = null,
    content: @Composable (T) -> Unit,
) {
    val state = remember { SeekableTransitionState(target) }
    val transition = rememberTransition(state, label)
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val radius = rememberNavSystemCornerRadius()
    val motion = remember(view, radius) { BackPreviewMotion(view, radius) }
    val preferences = LocalBackGestures.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val parent = LocalChildDetail.current
    val child = remember { mutableStateOf(false) }
    val detailOpen = isDetail(target)
    DisposableEffect(parent, detailOpen) {
        if (detailOpen) parent?.value = true
        onDispose { if (detailOpen) parent?.value = false }
    }

    var previewing by remember { mutableStateOf(false) }
    var swiping by remember { mutableStateOf(false) }
    var committed by remember { mutableStateOf(false) }
    var restoreJob by remember { mutableStateOf<Job?>(null) }
    var swipeJob by remember { mutableStateOf<Job?>(null) }
    val canPop = onBack != null && previousPage != null && active &&
        detailOpen && !child.value && !committed

    LaunchedEffect(target) {
        restoreJob?.cancel()
        swipeJob?.cancel()
        if (committed) state.snapTo(target) else state.animateTo(target)
        committed = false
        previewing = false
        swiping = false
        motion.reset()
        if (motion.swipeTop.value != 1f) motion.swipeTop.snapTo(1f)
    }

    suspend fun preparePreview(previous: T) {
        restoreJob?.cancelAndJoin()
        restoreJob = null
        if (previewing && state.targetState == previous) return
        if (state.currentState != target || state.targetState != target) state.snapTo(target)
        previewing = true
        state.seekTo(0.001f, previous)
    }

    PredictiveBackHandler(enabled = canPop) { events ->
        val pop = onBack ?: return@PredictiveBackHandler
        if (swiping || !preferences.predictive || !ValueAnimator.areAnimatorsEnabled()) {
            events.collect { }
            if (!swiping) pop()
            return@PredictiveBackHandler
        }
        var direction = 0f
        try {
            events.collect { event ->
                if (event.inwardDirection == 0f) return@collect
                if (direction == 0f) {
                    motion.begin(event)
                    preparePreview(requireNotNull(previousPage)())
                    direction = event.inwardDirection
                }
                motion.drag(event)
            }
            // Hardware buttons and older Android releases send no progress.
            if (direction != 0f) {
                motion.exit(direction)
                committed = true
            }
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

    val swipe = Modifier.navSwipeDismiss(
        enabled = canPop && preferences.swipe && (!previewing || swiping),
        direction = if (rtl) NavSwipeDirection.RightToLeft else NavSwipeDirection.LeftToRight,
        animatedTop = motion.swipeTop,
        topIndex = 1,
        onGesture = { gesture ->
            if (gesture != null && !swiping) {
                swiping = true
                swipeJob = scope.launch { preparePreview(requireNotNull(previousPage)()) }
            }
        },
        onCancel = {
            swipeJob?.cancel()
            swipeJob = scope.launch {
                state.snapTo(target)
                swiping = false
                previewing = false
            }
        },
        onCommit = {
            // Miuix reports the decision before animating the remaining distance.
            // Keep both layers mounted until that animation finishes.
            val preparation = swipeJob
            swipeJob = scope.launch {
                preparation?.join()
                withTimeoutOrNull(1500) { snapshotFlow { motion.swipeTop.value }.first { it <= 0.001f } }
                committed = true
                onBack?.invoke()
            }
        },
    )

    transition.AnimatedContent(
        modifier = modifier.fillMaxSize().clipToBounds().then(swipe),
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
                .then(
                    when {
                        !previewing -> Modifier
                        swiping -> motion.horizontal(detail, if (rtl) -1f else 1f)
                        detail -> motion.foreground
                        else -> motion.background
                    },
                ),
        ) {
            CardWallpaper(
                visible = previewing || transition.isRunning || state.currentState != target,
                reuseParentBackdrop = previewing && !detail,
            ) {
                CompositionLocalProvider(LocalChildDetail provides if (isCurrent) child else null) {
                    content(page)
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
