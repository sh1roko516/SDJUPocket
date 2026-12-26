package com.sh1roko.sdjupocket.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

/** Keep the popup window until its exit transition completes, including outside taps and Back. */
@Composable
internal fun TopBarMenu(
    expanded: Boolean,
    anchorHeight: Int,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val visible = remember { MutableTransitionState(false) }
    visible.targetState = expanded
    if (!expanded && visible.isIdle && !visible.currentState) return
    val pivot = TransformOrigin(if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else 0f, 0f)
    Popup(
        alignment = Alignment.TopEnd,
        offset = IntOffset(0, anchorHeight),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        AnimatedVisibility(
            visibleState = visible,
            enter = fadeIn(tween(125)) + scaleIn(tween(205), initialScale = 0.88f, transformOrigin = pivot),
            exit = fadeOut(tween(115)) + scaleOut(tween(145), targetScale = 0.94f, transformOrigin = pivot),
        ) {
            Box(Modifier.pageInteraction(expanded)) { content() }
        }
    }
}
