package com.sh1roko.sdjupocket

import android.content.Intent
import android.os.Bundle
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.sh1roko.sdjupocket.data.local.SettingsStore
import com.sh1roko.sdjupocket.ui.component.AppLockGate
import com.sh1roko.sdjupocket.ui.component.ScreenshotHost
import com.sh1roko.sdjupocket.ui.screen.MainScreen
import com.sh1roko.sdjupocket.ui.theme.LocalIsDarkTheme
import com.sh1roko.sdjupocket.ui.theme.SdjupocketTheme
import com.sh1roko.sdjupocket.widget.WidgetKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 应用唯一 Activity。
 */
class MainActivity : ComponentActivity() {
    private val widgetRequest = mutableStateOf<WidgetKind?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveWidget(intent)
    }

    private fun receiveWidget(intent: Intent) {
        if (intent.action != WidgetKind.ACTION_OPEN ||
            intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        ) return
        val name = intent.getStringExtra(WidgetKind.EXTRA_KIND)
        widgetRequest.value = WidgetKind.entries.firstOrNull { it.name == name }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) receiveWidget(intent)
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
                legacySplash?.let { withTimeoutOrNull(FIRST_FRAME_WAIT_MS) { it.awaitFirstFrame() } }
                // A slow or failed wallpaper decode must never delay or skip the UI.
                withTimeoutOrNull(WALLPAPER_WAIT_MS) { wallpaper.await() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // Fall through to show the app without the optional wallpaper.
            } finally {
                if (legacySplash == null) decor.viewTreeObserver.removeOnPreDrawListener(hold)
            }
            showContent()
            legacySplash?.contentReady()
        }
    }

    private companion object {
        const val FIRST_FRAME_WAIT_MS = 800L
        const val WALLPAPER_WAIT_MS = 1_200L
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
                    ScreenshotHost(this@MainActivity) {
                        MainScreen(
                            recovery = intent.action == "com.sh1roko.sdjupocket.action.RECOVERY",
                            widgetRequest = widgetRequest.value,
                            onWidgetHandled = { widgetRequest.value = null },
                        )
                    }
                }
            }
        }
    }
}
