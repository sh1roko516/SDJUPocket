package com.sh1roko.sdjupocket

import android.os.Bundle
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.sh1roko.sdjupocket.data.local.SettingsStore
import com.sh1roko.sdjupocket.ui.component.AppLockGate
import com.sh1roko.sdjupocket.ui.screen.MainScreen
import com.sh1roko.sdjupocket.ui.theme.LocalIsDarkTheme
import com.sh1roko.sdjupocket.ui.theme.SdjupocketTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * 应用唯一 Activity。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val wallpaper = lifecycleScope.async(Dispatchers.IO) {
            SettingsStore.get(applicationContext).wallpaper.load()
        }
        enableEdgeToEdge()
        val legacySplash = LaunchMotion.install(this)
        // On Android 12+ the system draws the animated icon during first-frame preparation.
        val decor = window.decorView
        val hold = ViewTreeObserver.OnPreDrawListener { false }
        if (legacySplash == null) decor.viewTreeObserver.addOnPreDrawListener(hold)
        lifecycleScope.launch {
            try {
                legacySplash?.awaitFirstFrame()
                wallpaper.await()
            } finally {
                if (legacySplash == null) decor.viewTreeObserver.removeOnPreDrawListener(hold)
            }
            showContent()
            legacySplash?.contentReady()
        }
    }

    private fun showContent() {
        setContent {
            SdjupocketTheme {
                val dark = LocalIsDarkTheme.current
                LaunchedEffect(dark) {
                    // Apply the window background after attachment, as in MiuixPredictiveBack.
                    // On Flyme the initial window alone can yield just start/end callbacks.
                    window.setBackgroundDrawableResource(if (dark) android.R.color.black else android.R.color.white)
                    val insets = WindowCompat.getInsetsController(window, window.decorView)
                    insets.isAppearanceLightStatusBars = !dark
                    insets.isAppearanceLightNavigationBars = !dark
                }
                // 启动解锁：开启 PIN / 生物识别后先验证再进主界面
                AppLockGate {
                    MainScreen()
                }
            }
        }
    }
}
