package com.sh1roko.sdjupocket.ui.screen.station

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.data.remote.station.StationPage
import com.sh1roko.sdjupocket.data.remote.station.StationProfiles
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.ui.component.AnimatedDetailPage
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.SettingActionRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.SubPageScaffold
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import top.yukonga.miuix.kmp.basic.Text

@Composable
internal fun SecurePickupWindow() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        val secure = window.attributes.flags and flag != 0
        if (!secure) window.addFlags(flag)
        onDispose { if (!secure) window.clearFlags(flag) }
    }
}

@Composable
internal fun TaobaoAccountScreen(onBack: () -> Unit, active: Boolean) {
    SecurePickupWindow()
    val session = ServiceLocator.sessionStore
    val supported = remember { StationProfiles.supported() }
    var linked by remember { mutableStateOf(session.stationLinked) }
    var attempt by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun unlink() {
        val old = session.stationProfile
        if (old != null && session.detachStation(old)) StationProfiles.clear(old)
        linked = false
        attempt = null
    }
    fun cancel() {
        if (attempt != null) unlink()
    }

    AnimatedDetailPage(
        target = attempt,
        isDetail = { it != null },
        label = "Taobao sign in",
        previousPage = { null },
        active = active,
        onBack = { cancel() },
    ) { profile ->
        if (profile == null) {
            SubPageScaffold(title = "淘宝账号", onBack = onBack) {
                SettingsSection("菜鸟驿站") {
                    Text(
                        when {
                            !supported -> "当前 WebView 不支持账号隔离，请更新 Android 系统 WebView。"
                            linked -> "已关联淘宝账号，进入驿站时将核验登录状态。"
                            else -> message ?: "登录淘宝后，可查看身份码、待取包裹和添加包裹。"
                        },
                        modifier = Modifier.padding(16.dp),
                    )
                    if (linked) {
                        SettingsRowDivider()
                        SettingActionRow(
                            title = "退出淘宝账号", danger = true, trailingText = "退出",
                            onClick = { unlink(); message = "已退出本机淘宝会话" },
                        )
                    } else if (supported) {
                        SettingsRowDivider()
                        SettingActionRow(title = "登录淘宝", trailingText = "官方网页登录", onClick = {
                            unlink()
                            message = null
                            checking = false
                            attempt = session.startStationLogin()
                            if (attempt == null) message = "校园会话已失效，请先重新登录校园账号"
                        })
                    }
                }
                Text("登录和安全验证由淘宝完成。会话仅供本机当前校园账号使用，退出校园账号时解除关联。身份码和包裹信息不会写入备份。",
                    modifier = Modifier.padding(16.dp))
            }
        } else if (active && profile == attempt) {
            InkScaffold(
                title = "淘宝登录",
                onBack = { cancel() },
                actions = { TopBarAction("验证登录", enabled = !checking) { checking = true } },
            ) { padding ->
                val size = Modifier.fillMaxSize().padding(padding).imePadding()
                if (checking) {
                    Column(size) { Text("正在核验驿站身份码…", modifier = Modifier.padding(20.dp)) }
                    StationDocument(StationPage.Identity, profile, size) { result ->
                        if (result is PickupResult.Identity && session.confirmStationLogin(profile)) {
                            linked = true
                            attempt = null
                            onBack()
                        } else {
                            message = (result as? PickupResult.Error)?.message ?: "未完成淘宝登录，请重试"
                            cancel()
                        }
                    }
                } else {
                    TaobaoLogin(
                        profile = profile,
                        modifier = size,
                        onReturn = { checking = true },
                        onFailure = { message = "淘宝登录页加载失败，请重试"; cancel() },
                    )
                }
            }
        }
    }
}
