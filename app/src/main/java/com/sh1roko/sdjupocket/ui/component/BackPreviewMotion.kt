package com.sh1roko.sdjupocket.ui.component

import android.view.View
import androidx.navigationevent.NavigationEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

internal data class BackGestures(val predictive: Boolean = true, val swipe: Boolean = false)
internal val LocalBackGestures = compositionLocalOf { BackGestures() }

private val decelerate = CubicBezierEasing(0f, 0f, 0f, 1f)
private val finishEasing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

// Match MiuixPredictiveBack. Ignore the small progress jitter on initial edge contact.
internal const val BACK_DEAD_ZONE = 0.015f

internal fun backProgress(raw: Float): Float =
    decelerate.transform(((raw - BACK_DEAD_ZONE) / (1f - BACK_DEAD_ZONE)).coerceIn(0f, 1f))

/** Follow system progress, falling back to coordinates from the same system gesture.
 * Once the system reports progress, zero is a real reversal, not missing data. */
internal class SystemBackProgress(edge: Int, private val startX: Float, private val width: Int) {
    private val direction = backDirection(edge, startX, width)
    private var hasSystemProgress = false

    fun update(progress: Float, touchX: Float): Float {
        if (progress > 0f) hasSystemProgress = true
        if (hasSystemProgress) return progress.coerceIn(0f, 1f)
        if (width <= 0 || !startX.isFinite() || !touchX.isFinite()) return 0f
        return ((touchX - startX) * direction / width).coerceIn(0f, 1f)
    }
}

internal fun backScrim(distance: Float, width: Float): Float =
    if (distance <= 0f || width <= 0f) 0f else (1f - distance / width).coerceIn(0f, 0.8f) * (120f / 255f)

internal fun backDirection(edge: Int, touchX: Float, width: Int): Float = when (edge) {
    NavigationEvent.EDGE_LEFT -> 1f
    NavigationEvent.EDGE_RIGHT -> -1f
    else -> if (touchX < width / 2f) 1f else -1f
}

/** Only layer and draw lambdas observe individual gesture frames. */
internal class BackPreviewMotion(private val view: View, radius: Dp) {
    private var offset by mutableFloatStateOf(0f)
    private var pivotY by mutableFloatStateOf(0f)
    private val corners = RoundedCornerShape(radius)
    private val peek = 56f * view.resources.displayMetrics.density
    val swipeTop = Animatable(1f)

    val foreground = Modifier.graphicsLayer {
        val progress = (abs(offset) / peek).coerceAtMost(1f)
        val inset = (82.dp.toPx() / size.width.coerceAtLeast(1f)).coerceAtMost(0.5f)
        transformOrigin = TransformOrigin(
            if (offset < 0f) inset else 1f - inset,
            (pivotY / size.height.coerceAtLeast(1f)).coerceIn(0f, 1f),
        )
        scaleX = 1f - 0.1f * progress
        scaleY = scaleX
        translationX = offset
        shape = corners
        clip = progress > 0f
        shadowElevation = 12.dp.toPx() * progress
    }

    val background = Modifier.drawWithContent {
        drawContent()
        drawRect(Color.Black, alpha = backScrim(abs(offset), size.width))
    }

    private var direction = 0f
    val tracking get() = direction != 0f

    fun begin(event: NavigationEvent) {
        direction = backDirection(event.swipeEdge, event.touchX, view.width)
        val origin = IntArray(2)
        view.getLocationOnScreen(origin)
        pivotY = event.touchY - origin[1]
    }

    fun drag(progress: Float) {
        offset = direction * peek * backProgress(progress)
    }

    suspend fun revealWithoutProgress() {
        animate(offset, direction * peek * 0.72f, animationSpec = tween(140, easing = finishEasing)) {
            value, _ -> offset = value
        }
    }

    suspend fun exit() {
        animate(offset, direction * (view.width + peek), animationSpec = tween(380, easing = finishEasing)) {
            value, _ -> offset = value
        }
    }

    suspend fun restore() {
        animate(offset, 0f, animationSpec = tween(320, easing = finishEasing)) { value, _ -> offset = value }
    }

    fun reset() {
        direction = 0f
        offset = 0f
    }
}

// The same depth convention as NavTransitions.MiuixDefault, mirrored for RTL.
internal fun Modifier.horizontalBack(motion: BackPreviewMotion, detail: Boolean, rtl: Boolean) = graphicsLayer {
    val depth = motion.swipeTop.value.coerceIn(0f, 1f)
    val direction = if (rtl) -1f else 1f
    translationX = direction * size.width * if (detail) 1f - depth else -0.25f * depth
    if (!detail) alpha = 1f - 0.1f * depth
}
