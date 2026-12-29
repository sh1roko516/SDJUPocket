package com.sh1roko.sdjupocket.ui.screen.station

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import com.sh1roko.sdjupocket.ui.component.QueryPlaceholder
import com.sh1roko.sdjupocket.ui.component.SecureWindow
import com.sh1roko.sdjupocket.ui.component.SettingActionRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.SubPageScaffold
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.confirmAction
import top.yukonga.miuix.kmp.basic.Text

@Composable
internal fun TaobaoAccountScreen(onBack: () -> Unit, active: Boolean) {
    SecureWindow()
    val session = ServiceLocator.sessionStore
    val supported = remember { StationProfiles.supported() }
    val account = session.stationAccounts.collectAsState().value
    val linked = account.linked
    var attempt by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun cancel(profile: String?) {
        if (profile == null || profile != attempt) return
        if (session.detachStation(profile, linked = false)) StationProfiles.clear(profile)
        attempt = null
        checking = false
    }

    // A different window may have taken over the browser. Never cancel its login.
    val mine = attempt
    DisposableEffect(mine) {
        onDispose {
            if (mine != null && session.detachStation(mine, linked = false)) StationProfiles.clear(mine)
        }
    }
    LaunchedEffect(account, mine) {
        if (mine != null && mine != account.profile && session.stationAccounts.value === account) {
            cancel(mine)
            message = "淘宝账号已在其他窗口更新"
        }
    }

    AnimatedDetailPage(
        target = attempt,
        isDetail = { it != null },
        label = "Taobao sign in",
        previousPage = { null },
        active = active,
        onBack = { cancel(mine) },
    ) { profile ->
        if (profile == null) key(account) {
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
                            onClick = confirmAction(
                                "退出淘宝账号？", "将清除本机的淘宝登录状态。再次查看取件信息时需要重新登录。", "退出",
                            ) {
                                val old = account.activeProfile
                                if (old != null && session.detachStation(old)) {
                                    StationProfiles.clear(old)
                                    message = "已退出本机淘宝会话"
                                }
                            },
                        )
                    } else if (supported) {
                        SettingsRowDivider()
                        SettingActionRow(title = "登录淘宝", trailingText = "官方网页登录", onClick = {
                            val next = session.startStationLogin(account)
                            if (next != null) {
                                account.profile?.let { StationProfiles.clear(it) }
                                message = null
                                checking = false
                                attempt = next
                            } else message = "账号状态已改变，请重新打开登录页"
                        })
                    }
                }
                Text("登录和安全验证由淘宝完成。会话仅供本机当前校园账号使用，退出校园账号时解除关联。身份码和包裹信息不会写入备份。",
                    modifier = Modifier.padding(16.dp))
            }
        } else if (active && profile == attempt && account.profile == profile && !linked) {
            InkScaffold(
                title = "淘宝登录",
                onBack = { cancel(mine) },
                actions = { TopBarAction(if (checking) "验证中" else "验证登录", busy = checking) { checking = true } },
            ) { padding ->
                val size = Modifier.fillMaxSize().padding(padding).imePadding()
                if (checking) {
                    Column(size) { QueryPlaceholder("正在核验驿站身份码…", Modifier.padding(20.dp)) }
                    StationDocument(StationPage.Identity, profile, size, use = StationUse.Account) { result ->
                        if (result is PickupResult.Identity && session.confirmStationLogin(profile)) {
                            attempt = null
                            onBack()
                        } else {
                            message = (result as? PickupResult.Error)?.message ?: "未完成淘宝登录，请重试"
                            cancel(profile)
                        }
                    }
                } else {
                    TaobaoLogin(
                        profile = profile,
                        modifier = size,
                        onReturn = { if (attempt == profile) checking = true },
                        onFailure = {
                            if (attempt == profile) {
                                message = "淘宝登录页加载失败，请重试"
                                cancel(profile)
                            }
                        },
                    )
                }
            }
        }
    }
}
