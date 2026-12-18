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

    init {
        decor.addView(cover, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        cover.doOnPreDraw {
            val icon = cover.drawable as AnimatedVectorDrawable
            icon.registerAnimationCallback(object : Animatable2.AnimationCallback() {
                override fun onAnimationEnd(drawable: Drawable) {
                    motionFinished = true
                    revealIfReady()
                }
            })
            icon.start()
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

    private fun revealIfReady() {
        if (!contentReady || !motionFinished) return
        cover.animate().alpha(0f).setDuration(80L)
            .setInterpolator(PathInterpolator(0.35f, 0f, 0.65f, 1f))
            .withEndAction { decor.removeView(cover) }
            .start()
    }

    companion object {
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
