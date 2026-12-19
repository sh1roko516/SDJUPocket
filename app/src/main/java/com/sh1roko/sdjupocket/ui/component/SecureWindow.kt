package com.sh1roko.sdjupocket.ui.component

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect

@Composable
internal fun SecureWindow() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        val secure = window.attributes.flags and flag != 0
        if (!secure) window.addFlags(flag)
        onDispose { if (!secure) window.clearFlags(flag) }
    }
}
