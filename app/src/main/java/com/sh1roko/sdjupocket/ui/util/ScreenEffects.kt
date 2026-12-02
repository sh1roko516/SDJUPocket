package com.sh1roko.sdjupocket.ui.util

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView

/**
 * 达达码页需要：屏幕常亮 + 亮度最大。
 * 进入组合时设置，离开时恢复原亮度。
 */
@Composable
fun KeepScreenOnBrightnessEffect() {
    val view = LocalView.current
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val previousKeepScreenOn = view.keepScreenOn
        view.keepScreenOn = true
        val window = context.findActivity()?.window
        val previousBrightness = window?.attributes?.screenBrightness
        if (window != null) {
            window.attributes = window.attributes.apply { screenBrightness = 1f }
        }
        onDispose {
            view.keepScreenOn = previousKeepScreenOn
            if (window != null) {
                window.attributes = window.attributes.apply {
                    screenBrightness = previousBrightness ?: -1f
                }
            }
        }
    }
}

private fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
