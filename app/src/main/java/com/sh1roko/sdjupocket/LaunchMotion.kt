package com.sh1roko.sdjupocket

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.drawable.Animatable2
import android.graphics.drawable.AnimatedVectorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.ImageView
import androidx.core.view.doOnPreDraw
import kotlinx.coroutines.CompletableDeferred

/** Android 8–11 only. On newer devices the system plays the vector and owns the exit. */
internal class LaunchMotion private constructor(activity: Activity) {
    private val decor = activity.window.decorView as ViewGroup
    private val cover = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.CENTER
        setBackgroundResource(R.color.launch_background)
        setImageResource(R.drawable.launch_motion)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = true
    }
    private val firstFrame = CompletableDeferred<Unit>()
    private var contentReady = false
    private var motionFinished = false
    private var revealed = false
    private var icon: AnimatedVectorDrawable? = null
    private val callback = object : Animatable2.AnimationCallback() {
        override fun onAnimationEnd(drawable: Drawable) = finishMotion()
    }
    private val watchdog = Runnable { finishMotion() }

    init {
        decor.addView(cover, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        // A cancelled or stalled animator may never deliver onAnimationEnd; never let the
        // full-screen cover keep intercepting input forever.
        cover.postDelayed(watchdog, ANIMATION_WATCHDOG_MS)
        cover.doOnPreDraw {
            val drawable = cover.drawable as? AnimatedVectorDrawable ?: run {
                finishMotion()
                return@doOnPreDraw
            }
            icon = drawable
            drawable.registerAnimationCallback(callback)
            drawable.start()
            // Start composing as soon as the first logo frame is submitted to RenderThread.
            cover.post { firstFrame.complete(Unit) }
        }
    }

    suspend fun awaitFirstFrame() = firstFrame.await()

    fun contentReady() {
        decor.doOnPreDraw {
            contentReady = true
            revealIfReady()
        }
    }

    private fun finishMotion() {
        if (motionFinished) return
        motionFinished = true
        revealIfReady()
    }

    private fun revealIfReady() {
        if (!contentReady || !motionFinished || revealed) return
        revealed = true
        cover.removeCallbacks(watchdog)
        cover.animate().alpha(0f).setDuration(80L)
            .setInterpolator(PathInterpolator(0.35f, 0f, 0.65f, 1f))
            .withEndAction {
                runCatching { icon?.unregisterAnimationCallback(callback) }
                decor.removeView(cover)
            }
            .start()
    }

    companion object {
        private const val ANIMATION_WATCHDOG_MS = 2_500L
        private var firstLaunch = true

        fun install(activity: Activity): LaunchMotion? {
            // Transferring the system SplashScreenView to the Activity exposes a frame
            // of the underlying UI on Flyme. Leave its native transition intact.
            if (Build.VERSION.SDK_INT >= 31 || !firstLaunch) return null
            firstLaunch = false
            return if (ValueAnimator.areAnimatorsEnabled()) LaunchMotion(activity) else null
        }
    }
}
