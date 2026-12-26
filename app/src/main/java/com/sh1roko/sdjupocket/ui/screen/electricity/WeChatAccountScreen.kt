package com.sh1roko.sdjupocket.ui.screen.electricity

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.rememberScrollState
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.ui.component.*
import com.sh1roko.sdjupocket.ui.viewmodel.ElectricityLoginState
import com.sh1roko.sdjupocket.ui.viewmodel.ElectricityLoginViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.WeChatAccountInfo
import com.sh1roko.sdjupocket.ui.viewmodel.WeChatStatus
import com.sh1roko.sdjupocket.ui.viewmodel.qrSecondsLeft
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.ArrowRight
import top.yukonga.miuix.kmp.icon.basic.Check
import top.yukonga.miuix.kmp.icon.extended.Scan
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Both login information and electricity settings open this destination. */
@Composable
internal fun WeChatAccountScreen(
    onBack: () -> Unit,
    active: Boolean,
    onConnected: () -> Unit = onBack,
    viewModel: ElectricityLoginViewModel = viewModel(),
) {
    val login by viewModel.state.collectAsState()
    val context = LocalContext.current
    var info by remember { mutableStateOf<WeChatAccountInfo?>(null) }
    var readFailed by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var pickerError by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (active && uri != null) viewModel.start(uri)
    }
    fun chooseFile() {
        pickerError = false
        try {
            picker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream"))
        } catch (_: ActivityNotFoundException) {
            pickerError = true
        }
    }

    DisposableEffect(active, viewModel) {
        onDispose { if (active) viewModel.leavePage() }
    }
    LifecycleResumeEffect(Unit) {
        revision++
        onPauseOrDispose { }
    }
    LaunchedEffect(active, login.connected) {
        if (active && login.connected) {
            viewModel.acknowledgeLogin()
            Toast.makeText(context, "微信小程序登录成功", Toast.LENGTH_SHORT).show()
            onConnected()
        }
    }
    LaunchedEffect(active, revision, login.busy) {
        if (!active) return@LaunchedEffect
        if (login.busy) {
            info = null
            scroll.scrollTo(0)
            return@LaunchedEffect
        }
        readFailed = false
        try {
            info = viewModel.accountInfo()
            val untilExpiry = (info?.expiresAt ?: 0L) - System.currentTimeMillis()
            if (untilExpiry > 0) {
                delay(untilExpiry)
                revision++
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            readFailed = true
        }
    }

    InkScaffold(title = "微信小程序账号", onBack = onBack) { padding ->
        PageContent(padding, scrollState = scroll, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val account = info
            when {
                login.busy -> LoginProgress(login, onCancel = viewModel::cancel)
                readFailed -> AppCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(18.dp)) {
                    Text("暂时无法读取登录状态")
                    TopBarAction("重试") { revision++ }
                }
                account == null -> QueryPlaceholder("正在读取登录状态…")
                else -> {
                    val status = account.status(System.currentTimeMillis())
                    val connected = status == WeChatStatus.Connected
                    val replace = confirmAction(
                        "更换运行时？", "新安装包验证通过后会清除当前小程序授权，需要重新扫码。取消选择或验证失败会保留原配置。",
                        "选择安装包", ::chooseFile,
                    )
                    val scan = { pickerError = false; viewModel.start() }
                    val rescan = confirmAction(
                        "重新扫码登录？", "重新扫码会更新本机的微信会话。生成二维码后取消，可能需要再次扫码才能自动续期。", "继续", scan,
                    )
                    AppCard(Modifier.fillMaxWidth().resultEntrance(), insideMargin = PaddingValues(20.dp)) {
                        AccountHeading(
                            title = when (status) {
                                WeChatStatus.Connected -> "已登录"
                                WeChatStatus.Expired -> "授权已过期"
                                WeChatStatus.Ready -> "微信扫码登录"
                                WeChatStatus.NeedsImport -> "首次登录"
                            },
                            checked = connected,
                        )
                        AccountNote(when (status) {
                            WeChatStatus.Connected -> if (account.runtimeName != null)
                                "已关联当前校园账号，可用于宿舍用电和达达码。"
                            else "当前授权仍有效。重新导入运行时后可恢复自动续期。"
                            WeChatStatus.Expired -> "可重新扫码更新宿舍用电和达达码的授权。"
                            WeChatStatus.Ready -> "请使用已绑定校园服务的微信扫码，登录后可查询宿舍用电并使用达达码。"
                            WeChatStatus.NeedsImport -> "选择 WeAppDev 2.4.0 安装包，验证通过后会显示微信登录二维码。安装包仅在本机处理。"
                        })
                        if (pickerError || login.message.isNotBlank()) {
                            Spacer(Modifier.height(12.dp))
                            AccountNote(if (pickerError) "无法打开文件选择器，请检查系统文件管理器。" else login.message,
                                error = pickerError || login.failed)
                        }
                        if (!connected || account.runtimeName == null) {
                            Spacer(Modifier.height(18.dp))
                            Button(
                                onClick = when {
                                    connected -> replace
                                    account.runtimeName == null -> ::chooseFile
                                    else -> scan
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColorsPrimary(),
                            ) {
                                Text(when {
                                    account.runtimeName == null -> "选择 APK 并登录"
                                    status == WeChatStatus.Expired -> "重新扫码登录"
                                    else -> "生成登录二维码"
                                })
                            }
                        }
                    }
                    if (account.runtimeName != null || account.expiresAt != null) {
                        AccountManagement(
                            account, connected,
                            onReplace = if (account.expiresAt == null) ::chooseFile else replace,
                            onRescan = rescan,
                            onClear = viewModel::clearLogin,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountManagement(
    info: WeChatAccountInfo,
    connected: Boolean,
    onReplace: () -> Unit,
    onRescan: () -> Unit,
    onClear: (Boolean) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    AppCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(vertical = 2.dp)) {
        if (info.runtimeName != null) {
            SettingsRow(
                title = "登录运行时", subtitle = info.runtimeName,
                modifier = Modifier.semantics { stateDescription = if (expanded) "已展开" else "已收起" },
                onClick = { expanded = !expanded },
                trailing = {
                    val rotation by animateFloatAsState(if (expanded) -90f else 90f, label = "runtime disclosure")
                    Icon(MiuixIcons.Basic.ArrowRight, null, Modifier.size(18.dp).rotate(rotation),
                        tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                },
            )
            AnimatedVisibility(expanded) {
                Column {
                    SettingsRowDivider()
                    SettingActionRow("更换安装包", onReplace, trailingText = "选择 APK")
                    SettingsRowDivider()
                    SettingActionRow("移除运行时", danger = true, trailingText = "移除", onClick = confirmAction(
                        "移除运行时？", "同时清除本机小程序授权，保留房间号和历史记录。再次登录需要重新导入安装包。", "移除",
                    ) { onClear(true) })
                }
            }
            if (connected) {
                SettingsRowDivider()
                SettingActionRow("微信授权", onRescan, trailingText = "重新扫码")
            }
        }
        if (info.expiresAt != null) {
            if (info.runtimeName != null) SettingsRowDivider()
            SettingActionRow("小程序账号", danger = true, trailingText = "退出登录", onClick = confirmAction(
                "退出微信小程序账号？", "清除本机授权，保留运行时、房间号和历史记录。宿舍用电和达达码将尝试其他可用来源。", "退出",
            ) { onClear(false) })
        }
    }
}

@Composable
private fun AccountHeading(title: String, checked: Boolean, busy: Boolean = false) {
    val accent = MiuixTheme.colorScheme.primary
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val spin = if (busy) rememberInfiniteTransition(label = "login progress").animateFloat(
            0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "login angle",
        ) else null
        Box(
            Modifier.size(60.dp).background(accent.copy(alpha = 0.1f), CircleShape).drawBehind {
                if (spin != null) drawArc(accent, spin.value, 96f, false, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            }, contentAlignment = Alignment.Center,
        ) {
            Icon(if (checked) MiuixIcons.Basic.Check else MiuixIcons.Scan, null, Modifier.size(32.dp),
                tint = MiuixTheme.colorScheme.onSurface)
        }
        Spacer(Modifier.height(14.dp))
        Text(title, textAlign = TextAlign.Center, style = MiuixTheme.textStyles.title3,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

@Composable
private fun AccountNote(message: String, error: Boolean = false) {
    Text(message, textAlign = TextAlign.Center, style = MiuixTheme.textStyles.footnote1,
        color = if (error) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.fillMaxWidth())
}

@Composable
private fun LoginProgress(login: ElectricityLoginState, onCancel: () -> Unit) {
    AppCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(18.dp)) {
        Column(Modifier.fillMaxWidth().animateContentSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            val qr = login.qr
            if (qr != null) {
                SecureWindow()
                Text("请使用微信扫码", style = MiuixTheme.textStyles.title3)
                Spacer(Modifier.height(10.dp))
                Image(
                    qr.asImageBitmap(), contentDescription = "微信登录二维码",
                    modifier = Modifier.widthIn(max = 244.dp).fillMaxWidth().aspectRatio(1f).resultEntrance(rise = 0.dp)
                        .background(Color.White, RoundedCornerShape(16.dp)).padding(12.dp),
                )
                Spacer(Modifier.height(10.dp))
            } else {
                AccountHeading(login.message, checked = login.scanned, busy = !login.scanned)
            }
            if (qr != null || login.scanned) QrCountdown(login.expiresAt)
            if (!login.clearing) {
                Spacer(Modifier.height(12.dp))
                Button(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                    Text(if (login.importing) "取消导入" else "取消登录")
                }
            }
        }
    }
}

@Composable
private fun QrCountdown(expiresAt: Long) {
    var seconds by remember(expiresAt) { mutableLongStateOf(qrSecondsLeft(expiresAt, System.currentTimeMillis())) }
    LaunchedEffect(expiresAt) {
        while (seconds > 0) {
            delay(minOf(1_000L, (expiresAt - System.currentTimeMillis()).coerceAtLeast(1)))
            seconds = qrSecondsLeft(expiresAt, System.currentTimeMillis())
        }
    }
    AccountNote(if (seconds > 0) "剩余 $seconds 秒" else "二维码已过期")
}
