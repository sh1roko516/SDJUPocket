package com.sh1roko.sdjupocket.ui.component

import android.os.Build
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs

// This device sends a start and a decision, but no progress for physical gestures.
// Other devices switch to this path after a gesture with no useful progress.
internal fun needsEdgeBackCompat(): Boolean =
    Build.VERSION.SDK_INT == 36 && Build.MODEL.equals("MEIZU 20", ignoreCase = true)

internal fun edgeBandTop(height: Int, band: Int): Int =
    ((height - band).coerceAtLeast(0) * 0.56f).toInt()

internal fun edgeDragIsVertical(inward: Float, vertical: Float, slop: Float): Boolean =
    abs(vertical) > slop && abs(vertical) > abs(inward)

internal fun commitEdgeBack(distance: Float, speed: Float, width: Float, density: Float): Boolean {
    if (speed < -400f * density) return false
    return distance >= minOf(width * 0.18f, 72f * density) ||
        (distance >= 24f * density && speed >= 550f * density)
}

/**
 * Reserve only the middle 200 dp on each side, only for an active back destination.
 * The hit test uses the same bounds as the system exclusion. Keep this modifier
 * outside the moving page so its coordinates remain stationary throughout the drag.
 */
@Composable
internal fun Modifier.edgeBackGesture(
    enabled: Boolean,
    onStart: (direction: Float, y: Float) -> Boolean,
    onDrag: (Float) -> Unit,
    onFinish: (Boolean) -> Unit,
): Modifier {
    if (!enabled || Build.VERSION.SDK_INT < 29) return this
    val density = LocalDensity.current
    val layout = LocalLayoutDirection.current
    if (WindowInsets.ime.getBottom(density) > 0) return this
    val gestures = WindowInsets.systemGestures
    val cap = with(density) { 24.dp.roundToPx() }
    val left = gestures.getLeft(density, layout).coerceAtMost(cap)
    val right = gestures.getRight(density, layout).coerceAtMost(cap)
    if (left == 0 && right == 0) return this
    val band = with(density) { 200.dp.toPx().toInt() }
    val start by rememberUpdatedState(onStart)
    val drag by rememberUpdatedState(onDrag)
    val finish by rememberUpdatedState(onFinish)
    return systemGestureExclusion { coordinates ->
        val top = edgeBandTop(coordinates.size.height, band)
        Rect(0f, top.toFloat(), left.toFloat(), minOf(coordinates.size.height, top + band).toFloat())
    }.systemGestureExclusion { coordinates ->
        val top = edgeBandTop(coordinates.size.height, band)
        val width = coordinates.size.width.toFloat()
        Rect(width - right, top.toFloat(), width, minOf(coordinates.size.height, top + band).toFloat())
    }.pointerInput(left, right, band) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val width = size.width.toFloat()
            val top = edgeBandTop(size.height, band)
            if (down.position.y < top || down.position.y >= top + band) return@awaitEachGesture
            val direction = when {
                down.position.x < left -> 1f
                down.position.x >= width - right -> -1f
                else -> return@awaitEachGesture
            }
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            var started = false
            var commit = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val point = event.changes.singleOrNull() ?: break
                    if (point.id != down.id || point.isConsumed) break
                    val delta = point.position - down.position
                    val distance = delta.x * direction
                    tracker.addPosition(point.uptimeMillis, point.position)
                    if (!started) {
                        if (!point.pressed || edgeDragIsVertical(distance, delta.y, viewConfiguration.touchSlop)) break
                        if (distance <= viewConfiguration.touchSlop) continue
                        if (!start(direction, down.position.y)) break
                        started = true
                    }
                    point.consume()
                    drag((distance / width).coerceIn(0f, 1f))
                    if (!point.pressed) {
                        commit = event.type == PointerEventType.Release && commitEdgeBack(
                            distance, tracker.calculateVelocity().x * direction, width, this@pointerInput.density,
                        )
                        break
                    }
                }
            } finally {
                if (started) finish(commit)
            }
        }
    }
}
