package com.sh1roko.sdjupocket

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.core.view.WindowCompat
import com.sh1roko.sdjupocket.ui.component.AppLockGate
import com.sh1roko.sdjupocket.ui.screen.MainScreen
import com.sh1roko.sdjupocket.ui.theme.LocalIsDarkTheme
import com.sh1roko.sdjupocket.ui.theme.SdjupocketTheme

/**
 * 应用唯一 Activity。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
