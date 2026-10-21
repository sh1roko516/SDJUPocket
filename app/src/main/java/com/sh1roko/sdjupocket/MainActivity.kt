package com.sh1roko.sdjupocket

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.sh1roko.sdjupocket.ui.component.AppLockGate
import com.sh1roko.sdjupocket.ui.screen.MainScreen
import com.sh1roko.sdjupocket.ui.theme.SdjupocketTheme

/**
 * 应用唯一 Activity。
 * 当前阶段用简单的状态切换 tab，后续接入 Navigation。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SdjupocketTheme {
                // 启动解锁：开启 PIN / 生物识别后先验证再进主界面
                AppLockGate {
                    MainScreen()
                }
            }
        }
    }
}
