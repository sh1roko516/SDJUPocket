package com.sh1roko.sdjupocket.ui.component

import android.animation.ValueAnimator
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
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.delay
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
    tabIndex: ((T) -> Int)? = null,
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
    var localDrag by remember { mutableStateOf(false) }
    var useEdgeBand by remember { mutableStateOf(needsEdgeBackCompat()) }
    var stalledPreview by remember { mutableStateOf<Job?>(null) }
    var hadStalledStart by remember { mutableStateOf(false) }
    var restoreJob by remember { mutableStateOf<Job?>(null) }
    var prepareJob by remember { mutableStateOf<Job?>(null) }
    var exitJob by remember { mutableStateOf<Job?>(null) }
    var swipeJob by remember { mutableStateOf<Job?>(null) }
    val canPop = onBack != null && previousPage != null && active &&
        detailOpen && !child.value && !committed

    LaunchedEffect(target) {
        stalledPreview?.cancel()
        hadStalledStart = false
        localDrag = false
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
        stalledPreview?.cancel()
        // A slow start alone must not take the edges away from a working system.
        if (hadStalledStart && stalledPreview != null) useEdgeBand = true
        hadStalledStart = false
        if (swiping || exitJob?.isActive == true || committed) return
        if (!motion.tracking) {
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
        onBackCancelled = { if (!localDrag) finishBack(false) },
        onBackCompleted = { if (!localDrag) finishBack(true) },
    )

    // Observe the latest system frame independently of composing the previous page.
    // Seeking can take several frames on a cold screen and must not stall input.
    LaunchedEffect(navigation, canPop, preferences.predictive, target, motion) {
        if (!canPop || !preferences.predictive || !ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
        val previous = previousPage ?: return@LaunchedEffect
        snapshotFlow { navigation.transitionState }.collect { transitionState ->
            val progress = transitionState as? NavigationEventTransitionState.InProgress ?: return@collect
            if (progress.direction != NavigationEventTransitionState.TRANSITIONING_BACK ||
                exitJob?.isActive == true
            ) return@collect
            val event = progress.latestEvent
            if (localDrag || !motion.tracking || restoreJob?.isActive == true) {
                // The system owns an edge gesture even if a page drag also saw its first touch.
                localDrag = false
                swipeJob?.cancel()
                swiping = false
                restoreJob?.cancel()
                motion.begin(event)
                prepareJob = scope.launch { preparePreview(previous()) }
                // Some ROMs never follow a zero-progress start with a move. Reveal
                // a preview, but leave commit and cancellation entirely to Android.
                stalledPreview?.cancel()
                stalledPreview = scope.launch {
                    delay(100)
                    hadStalledStart = true
                    motion.revealWithoutProgress()
                }
            }
            if (event.progress > 0f || stalledPreview == null) {
                stalledPreview?.cancel()
                stalledPreview = null
                motion.drag(event.progress)
            }
        }
    }

    val edge = Modifier.edgeBackGesture(
        enabled = useEdgeBand && canPop && preferences.predictive && ValueAnimator.areAnimatorsEnabled(),
        onStart = { direction, y ->
            if (swiping || exitJob?.isActive == true || (motion.tracking && restoreJob?.isActive != true)) {
                false
            } else {
                restoreJob?.cancel()
                localDrag = true
                motion.beginLocal(direction, y)
                prepareJob = scope.launch { preparePreview(requireNotNull(previousPage)()) }
                true
            }
        },
        onDrag = { if (localDrag) motion.drag(it) },
        onFinish = { commit ->
            if (localDrag) {
                localDrag = false
                finishBack(commit)
            }
        },
    )

    val swipe = Modifier.navSwipeDismiss(
        enabled = tabIndex == null && canPop && preferences.swipe && (!previewing || swiping),
        direction = if (rtl) NavSwipeDirection.RightToLeft else NavSwipeDirection.LeftToRight,
        animatedTop = motion.swipeTop,
        topIndex = 1,
        onGesture = { gesture ->
            if (gesture != null && !swiping && !motion.tracking) {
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
            if (!swiping) return@commit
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
        modifier = modifier.fillMaxSize().clipToBounds().then(edge).then(swipe),
        transitionSpec = {
            if (previewing && !isDetail(targetState)) {
                // Keep both pages composed; the finger drives the outgoing layer directly.
                (fadeIn(initialAlpha = 1f) togetherWith fadeOut(targetAlpha = 1f)).apply {
                    targetContentZIndex = -1f
                }
            } else if (tabIndex != null) {
                slideBetweenTabs(tabIndex(targetState) > tabIndex(initialState))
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
                        swiping -> Modifier.horizontalBack(motion, detail, rtl)
                        detail -> motion.foreground
                        else -> motion.background
                    },
                ),
        ) {
            CardWallpaper(
                visible = previewing || (tabIndex == null && (transition.isRunning || state.currentState != target)),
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
