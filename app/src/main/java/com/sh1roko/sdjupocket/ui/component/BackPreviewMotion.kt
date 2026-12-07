package com.sh1roko.sdjupocket.ui.component

import android.util.Log
import android.view.View
import androidx.activity.BackEventCompat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.BuildConfig
import kotlin.math.abs
import kotlin.math.roundToInt

private val finishEasing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
private const val BACK_TRACE_TAG = "SdjuBackPreview"
private const val MAX_SHRINK = 0.15f

internal val BackEventCompat.inwardDirection: Float
    get() = when (swipeEdge) {
        BackEventCompat.EDGE_LEFT -> 1f
        BackEventCompat.EDGE_RIGHT -> -1f
        else -> 0f
    }

/** Gesture frames update the surface layer only, including the wallpaper drawn inside it. */
internal class BackPreviewMotion(private val windowView: View) {
    private var preview by mutableFloatStateOf(0f)
    private var slide by mutableFloatStateOf(0f)
    private var pivotY by mutableFloatStateOf(Float.NaN)
    private var windowLeft = 0f
    private var windowRight = 0f
    private var startTouchX = Float.NaN
    private var startProgress = 0f
    private var trace = false
    private var lastTracedTouchX = Float.NaN
    private var lastTracedProgress = Float.NaN
    private val corners = List(25) { RoundedCornerShape((it * 1.25f).dp) }

    val layer = Modifier.graphicsLayer {
        val depth = abs(preview)
        val direction = if (preview == 0f) slide else preview
        val inset = if (size.width > 0f) (82.dp.toPx() / size.width).coerceAtMost(0.35f) else 0f
        val pivotX = if (direction < 0f) inset else 1f - inset
        transformOrigin = TransformOrigin(
            pivotFractionX = pivotX,
            pivotFractionY = if (pivotY.isFinite() && size.height > 0f) {
                (pivotY / size.height).coerceIn(0f, 1f)
            } else 0.5f,
        )
        val shrink = MAX_SHRINK * depth
        scaleX = 1f - shrink
        scaleY = scaleX
        val trailingGap = if (slide < 0f) 1f - pivotX else pivotX
        translationX = size.width * (1f - shrink * trailingGap) * slide
        alpha = if (abs(slide) >= 1f) 0f else 1f
        shape = corners[(depth * corners.lastIndex).roundToInt()]
        clip = depth > 0f
    }

    fun begin(event: BackEventCompat) {
        val location = IntArray(2)
        windowView.getLocationOnScreen(location)
        windowLeft = location[0].toFloat()
        windowRight = windowLeft + windowView.width
        startTouchX = event.touchX
        startProgress = event.progress.coerceIn(0f, 1f)
        pivotY = event.touchY - location[1]
        trace = BuildConfig.DEBUG && Log.isLoggable(BACK_TRACE_TAG, Log.DEBUG)
        lastTracedTouchX = Float.NaN
        lastTracedProgress = Float.NaN
    }

    fun drag(event: BackEventCompat) {
        val direction = event.inwardDirection
        val oppositeEdge = if (direction < 0f) windowLeft else windowRight - 1f
        val availableTravel = (oppositeEdge - startTouchX) * direction
        val touchX = event.touchX
        // System progress can reach 1 while the finger is still moving. Start at the
        // first reported touch and use the remaining physical distance to the other edge.
        val travel = if (availableTravel > 0f && startTouchX in windowLeft..windowRight &&
            touchX in windowLeft..windowRight
        ) {
            (touchX - startTouchX) * direction / availableTravel
        } else {
            (event.progress - startProgress) / (1f - startProgress).coerceAtLeast(0.25f)
        }.coerceIn(0f, 1f)
        preview = direction * travel * (1.6f - 0.6f * travel)
        slide = direction * (travel * 0.22f)
        if (trace && (!lastTracedTouchX.isFinite() || abs(touchX - lastTracedTouchX) >= 12f ||
                abs(event.progress - lastTracedProgress) >= 0.1f)
        ) {
            Log.d(
                BACK_TRACE_TAG,
                "edge=${event.swipeEdge} x=$touchX progress=${event.progress} " +
                    "travel=$travel scale=${1f - MAX_SHRINK * abs(preview)} slide=$slide",
            )
            lastTracedTouchX = touchX
            lastTracedProgress = event.progress
        }
    }

    suspend fun exit(direction: Float) {
        if (trace) Log.d(BACK_TRACE_TAG, "commit slide=$slide")
        val duration = (170f + 180f * abs(direction - slide)).roundToInt().coerceAtMost(350)
        if (slide != direction) Animatable(slide).animateTo(direction, tween(duration, easing = finishEasing)) {
            slide = value
        }
        slide = direction
    }

    suspend fun restore() {
        if (trace) Log.d(BACK_TRACE_TAG, "restore slide=$slide")
        val startingPreview = preview
        val startingSlide = slide
        if (startingPreview != 0f || startingSlide != 0f) {
            Animatable(1f).animateTo(0f, tween(245, easing = finishEasing)) {
                preview = startingPreview * value
                slide = startingSlide * value
            }
        }
        reset()
    }

    fun reset() {
        preview = 0f
        slide = 0f
        pivotY = Float.NaN
        trace = false
    }
}
