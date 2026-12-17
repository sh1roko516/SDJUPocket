package com.sh1roko.sdjupocket.ui.component

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloat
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import top.yukonga.miuix.kmp.nav.gesture.navSwipeDismiss
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection

// Offscreen timetable pages can wait until the bottom tab has finished entering.
internal val LocalTabSettled = compositionLocalOf { true }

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
    retainBase: Boolean = false,
    tabs: List<T>? = null,
    retainTab: (T) -> Boolean = { false },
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
    var prepareJob by remember { mutableStateOf<Job?>(null) }
    var exitJob by remember { mutableStateOf<Job?>(null) }
    var swipeJob by remember { mutableStateOf<Job?>(null) }
    val canPop = onBack != null && previousPage != null && active &&
        detailOpen && !child.value && !committed

    LaunchedEffect(target) {
        prepareJob?.cancel()
        exitJob?.cancel()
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

    fun finishBack(commit: Boolean) {
        if (exitJob?.isActive == true || committed) return
        if (swiping) {
            swipeJob?.cancel()
            swiping = false
            if (!commit) {
                restoreJob = scope.launch {
                    state.snapTo(target)
                    motion.swipeTop.snapTo(1f)
                    previewing = false
                }
                return
            }
        }
        if (!motion.tracking || restoreJob?.isActive == true) {
            if (commit) onBack?.invoke()
            return
        }
        if (commit) {
            exitJob = scope.launch {
                prepareJob?.join()
                motion.exit()
                committed = true
                onBack?.invoke()
            }
        } else {
            prepareJob?.cancel()
            restoreJob = scope.launch {
                motion.restore()
                if (motion.swipeTop.value != 1f) motion.swipeTop.snapTo(1f)
                state.snapTo(target)
                motion.reset()
                previewing = false
            }
        }
    }

    val navigation = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    NavigationBackHandler(
        state = navigation,
        isBackEnabled = canPop,
        onBackCancelled = { finishBack(false) },
        onBackCompleted = { finishBack(true) },
    )

    // Android owns the entire edge. Never exclude a strip of the window, including
    // on devices that emit a start event followed only by cancellation or commit.
    val systemBackActive by remember(navigation) {
        derivedStateOf { navigation.transitionState is NavigationEventTransitionState.InProgress }
    }
    LaunchedEffect(navigation, canPop, preferences.predictive, target, motion) {
        if (!canPop || !preferences.predictive || !ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
        val previous = previousPage
        snapshotFlow { navigation.transitionState }.collect { transitionState ->
            val progress = transitionState as? NavigationEventTransitionState.InProgress ?: return@collect
            if (progress.direction != NavigationEventTransitionState.TRANSITIONING_BACK ||
                exitJob?.isActive == true
            ) return@collect
            val event = progress.latestEvent
            // Only the system can advance or reverse a preview. A stationary finger
            // may produce a long stream of zeroes, or no further samples at all.
            val fraction = backProgress(event.progress)
            if (!motion.tracking || restoreJob?.isActive == true) {
                if (fraction == 0f) return@collect
                swipeJob?.cancel()
                swiping = false
                restoreJob?.cancel()
                motion.begin(event)
                prepareJob = scope.launch { preparePreview(previous()) }
            }
            motion.drag(fraction)
        }
    }

    val swipe = Modifier.navSwipeDismiss(
        enabled = tabs == null && canPop && preferences.swipe && !systemBackActive &&
            (!previewing || swiping),
        direction = if (rtl) NavSwipeDirection.RightToLeft else NavSwipeDirection.LeftToRight,
        animatedTop = motion.swipeTop,
        topIndex = 1,
        onGesture = { gesture ->
            if (gesture != null && !systemBackActive && !swiping && !motion.tracking) {
                swiping = true
                swipeJob = scope.launch { preparePreview(requireNotNull(previousPage)()) }
            }
        },
        onCancel = cancel@{
            if (!swiping) return@cancel
            swipeJob?.cancel()
            swipeJob = scope.launch {
                state.snapTo(target)
                swiping = false
                previewing = false
            }
        },
        onCommit = commit@{
            if (!swiping || systemBackActive) return@commit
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

    Box(modifier.fillMaxSize().clipToBounds().then(swipe)) {
        if (retainBase) {
            // Only the root opts in. Preserve the active tab's scaffold, pager and bar layers
            // across detail visits. An unplaced base cannot draw or intercept input.
            val depth = transition.animateFloat(
                transitionSpec = { tween(durationMillis = 320, easing = FastOutSlowInEasing) },
                label = "detail depth",
            ) { if (isDetail(it)) 1f else 0f }
            val visible = !detailOpen || !isDetail(state.currentState) || transition.isRunning || previewing
            val interactive = !detailOpen && !previewing
            val transform = when {
                !previewing -> Modifier.graphicsLayer {
                    translationX = (if (rtl) 1f else -1f) * size.width * 0.2f * depth.value
                }
                swiping -> Modifier.horizontalBack(motion, detail = false, rtl = rtl)
                else -> motion.background
            }
            Box(
                Modifier.fillMaxSize().layout { measurable, constraints ->
                    val base = measurable.measure(constraints)
                    layout(base.width, base.height) {
                        if (visible) base.place(0, 0)
                    }
                }.then(transform).pageInteraction(interactive),
            ) {
                // Let the retained tabs slide over the window wallpaper. Creating a
                // second blur source here would invalidate every retained card.
                CardWallpaper(visible = visible && previewing, reuseParentBackdrop = true) {
                    CompositionLocalProvider(LocalChildDetail provides if (interactive) child else null) {
                        content(requireNotNull(previousPage)())
                    }
                }
            }
        }
        if (tabs != null) {
            transition.TabLayers(tabs, target, retainTab, previewing, rtl, motion) { page ->
                val selected = page == target
                CompositionLocalProvider(
                    LocalChildDetail provides if (selected) child else null,
                    LocalTabSettled provides (active && selected && state.currentState == target && !previewing),
                ) {
                    content(page)
                }
            }
            return@Box
        }
        transition.AnimatedContent(
            modifier = Modifier.fillMaxSize(),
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
            if (retainBase && !isDetail(page)) {
                // Keep the transition viewport full size. The real base is the sibling below.
                Box(Modifier.fillMaxSize())
                return@AnimatedContent
            }
            val isCurrent = contentKey(page) == contentKey(target)
            val detail = isDetail(page)
            Box(
                Modifier.fillMaxSize().pageInteraction(isCurrent && !previewing)
                    .then(
                        when {
                            !previewing -> Modifier
                            swiping -> Modifier.horizontalBack(motion, detail, rtl)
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
}

// Create tabs on demand. Only the two ends of a transition participate in layout,
// even when jumping over several previously visited tabs.
@Composable
private fun <T> Transition<T>.TabLayers(
    tabs: List<T>,
    selected: T,
    retainTab: (T) -> Boolean,
    previewing: Boolean,
    rtl: Boolean,
    motion: BackPreviewMotion,
    content: @Composable (T) -> Unit,
) {
    tabs.forEachIndexed { index, page ->
        key(page) {
            val visible = page == currentState || page == targetState
            var retained by remember { mutableStateOf(false) }
            if (visible || retained) {
                if (visible && retainTab(page)) SideEffect { retained = true }

                val transform = when {
                    !visible -> Modifier
                    previewing -> if (page == currentState) motion.foreground else motion.background
                    else -> {
                        val offset = animateFloat(
                            transitionSpec = { tween(durationMillis = 280, easing = FastOutSlowInEasing) },
                            label = "tab translation",
                        ) { state -> (index - tabs.indexOf(state)).coerceIn(-1, 1).toFloat() }
                        Modifier.graphicsLayer {
                            translationX = size.width * offset.value * (if (rtl) -1f else 1f)
                        }
                    }
                }
                Box(
                    Modifier.fillMaxSize().layout { measurable, constraints ->
                        if (visible) {
                            val tab = measurable.measure(constraints)
                            layout(tab.width, tab.height) { tab.place(0, 0) }
                        } else {
                            layout(constraints.minWidth, constraints.minHeight) {}
                        }
                    }.then(transform).pageInteraction(page == selected && !previewing),
                ) {
                    CardWallpaper(
                        visible = visible && previewing,
                        reuseParentBackdrop = previewing && page == targetState,
                    ) {
                        content(page)
                    }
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
    clearAndSetSemantics { hideFromAccessibility() }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
    }
}
