package com.sh1roko.sdjupocket.ui.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset

@Composable
internal fun <T> AnimatedDetailPage(
    target: T,
    isDetail: (T) -> Boolean,
    label: String,
    modifier: Modifier = Modifier,
    contentKey: (T) -> Any? = { it },
    content: @Composable (T) -> Unit,
) {
    val pageTransition = updateTransition(target, label = label)
    pageTransition.AnimatedContent(
        modifier = modifier.fillMaxSize().clipToBounds(),
        transitionSpec = { slideDetail(forward = isDetail(targetState)) },
        contentKey = contentKey,
    ) { page ->
        Box(Modifier.fillMaxSize().pageInteraction(contentKey(page) == contentKey(target))) {
            CardWallpaper(visible = pageTransition.isRunning || pageTransition.currentState != target) {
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
