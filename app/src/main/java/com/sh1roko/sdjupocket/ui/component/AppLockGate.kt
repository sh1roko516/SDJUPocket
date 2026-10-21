package com.sh1roko.sdjupocket.ui.component

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.data.local.SettingsStore
import com.sh1roko.sdjupocket.ui.screen.security.BiometricHelper
import com.sh1roko.sdjupocket.ui.screen.security.PinPad
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text

/**
 * 启动解锁门：开启 PIN / 生物识别后，进入主界面前先验证。
 *
 * 接线（由 lead 在 MainActivity 完成，1 行）：
 *   SdjupocketTheme { AppLockGate { MainScreen() } }
 */
@Composable
fun AppLockGate(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val store = remember(context) { SettingsStore.get(context) }
    val settings by store.settings.collectAsState()
    val pinEnabled by store.pinEnabled.collectAsState()
    val activity = remember(context) { BiometricHelper.findActivity(context) }
    val scope = rememberCoroutineScope()

    // 本次进程内是否已解锁；未设置 PIN 时直接放行
    var unlocked by rememberSaveable { mutableStateOf(!store.isPinEnabled) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun tryBiometric() {
        if (activity == null) return
        if (!settings.biometricUnlock || !BiometricHelper.isAvailable(context)) return
        BiometricHelper.authenticate(
            activity = activity,
            subtitle = "验证生物识别以解锁应用",
            onSuccess = { unlocked = true },
            onFailed = { reason -> error = reason },
        )
    }

    // 首次进入时自动拉起一次生物识别；用户取消后仍可用 PIN
    LaunchedEffect(Unit) {
        if (!unlocked) tryBiometric()
    }

    if (unlocked || !pinEnabled) {
        content()
    } else {
        PinPad(
            title = "应用已锁定",
            subtitle = "请输入 4 位 PIN 解锁",
            error = error,
            busy = busy,
            onPinEntered = { pin ->
                scope.launch {
                    busy = true
                    val ok = withContext(Dispatchers.Default) { store.verifyPin(pin) }
                    busy = false
                    if (ok) {
                        error = null
                        unlocked = true
                    } else {
                        error = "PIN 不正确"
                    }
                }
            },
            onCancel = {},
            modifier = modifier,
            footer = if (settings.biometricUnlock && activity != null) {
                {
                    Button(onClick = { tryBiometric() }) {
                        Text("使用生物识别解锁")
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                }
            } else {
                null
            },
        )
    }
}
