package com.sh1roko.sdjupocket.ui.screen.security

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.local.SettingsStore
import com.sh1roko.sdjupocket.ui.component.AnimatedDetailPage
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.ui.component.SettingSwitchRow
import com.sh1roko.sdjupocket.ui.component.SettingValueRow
import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.SubPageScaffold
import com.sh1roko.sdjupocket.ui.component.lock.BiometricHelper
import com.sh1roko.sdjupocket.ui.component.lock.PinPad
import com.sh1roko.sdjupocket.ui.component.resultEntrance
import com.sh1roko.sdjupocket.ui.viewmodel.PinMode
import com.sh1roko.sdjupocket.ui.viewmodel.SettingsViewModel
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 安全页，管理应用锁和隐私页面截屏保护。
 *
 * PIN 用 PBKDF2WithHmacSHA256 + 随机盐保存在本机 SharedPreferences（见 SettingsStore），
 * 生物识别用系统 BiometricPrompt（见 BiometricHelper）。
 */
@Composable
fun SecurityScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    active: Boolean = true,
    viewModel: SettingsViewModel = viewModel(),
) {
    val context = LocalContext.current
    val security by viewModel.security.collectAsState()
    val pinEnabled by viewModel.pinEnabled.collectAsState()
    val activity = remember(context) { BiometricHelper.findActivity(context) }
    var biometricMessage by remember { mutableStateOf<String?>(null) }

    if (active) {
        LifecycleStartEffect(viewModel) {
            onStopOrDispose { viewModel.cancelPinFlow() }
        }
    }
    LaunchedEffect(Unit) {
        viewModel.onBiometricAvailabilityChecked(BiometricHelper.isAvailable(context))
        viewModel.refreshPinState()
    }

    val pinMode = security.pinMode
    BackHandler(enabled = active && pinMode != null) { if (!security.busy) viewModel.cancelPinFlow() }
    AnimatedDetailPage(
        target = pinMode,
        isDetail = { it != null },
        label = "security PIN",
        active = active,
        modifier = modifier,
        contentKey = { it != null },
    ) { pageMode ->
        if (pageMode != null) {
            PinPad(
                pinLength = SettingsStore.PIN_LENGTH,
                title = when (pageMode) {
                    PinMode.Create -> if (pinEnabled) "设置新 PIN" else "设置 PIN"
                    PinMode.ConfirmCreate -> "再次输入以确认"
                    PinMode.VerifyToDisable -> "输入当前 PIN"
                    PinMode.VerifyToChange -> "输入当前 PIN"
                    PinMode.VerifyToUse -> "输入 PIN"
                },
                subtitle = when (pageMode) {
                    PinMode.Create -> "请设置 ${SettingsStore.PIN_LENGTH} 位数字 PIN"
                    PinMode.ConfirmCreate -> "请再次输入刚才的 ${SettingsStore.PIN_LENGTH} 位 PIN"
                    PinMode.VerifyToDisable -> "验证通过后将关闭 PIN 与生物识别"
                    PinMode.VerifyToChange -> "验证通过后可设置新 PIN"
                    PinMode.VerifyToUse -> null
                },
                error = security.message,
                busy = security.busy,
                onPinEntered = viewModel::submitPin,
                onCancel = viewModel::cancelPinFlow,
                modifier = Modifier,
            )
            return@AnimatedDetailPage
        }

        SubPageScaffold(title = "安全", onBack = onBack, modifier = Modifier) {
            val protectionEnabled by viewModel.screenshotProtection.collectAsState()
            SettingsSection(title = "隐私") {
                SettingSwitchRow(
                    title = "截屏保护",
                    subtitle = when {
                        protectionEnabled -> "阻止截取微信登录二维码、学习通账号、淘宝账号和菜鸟驿站页面。"
                        Build.VERSION.SDK_INT >= 34 -> "允许截屏和录屏。在隐私页面检测到截屏时轻提示，请勿分享敏感信息。"
                        else -> "允许截屏和录屏。当前系统不支持截屏提醒，请注意保护敏感信息。"
                    },
                    checked = protectionEnabled,
                    onCheckedChange = viewModel::setScreenshotProtection,
                )
            }

            SettingsSection(title = "应用锁") {
                SettingSwitchRow(
                    title = "PIN 锁屏",
                    subtitle = if (pinEnabled) {
                        "启动应用时需验证 ${SettingsStore.PIN_LENGTH} 位 PIN"
                    } else {
                        "设置 ${SettingsStore.PIN_LENGTH} 位数字 PIN，启动应用时先验证"
                    },
                    checked = pinEnabled,
                    enabled = !security.busy,
                    onCheckedChange = { enabled ->
                        if (enabled) viewModel.startCreatePin() else viewModel.startDisablePin()
                    },
                )
                SettingsRowDivider()
                SettingSwitchRow(
                    title = "生物识别解锁",
                    subtitle = if (security.biometricAvailable) {
                        "支持指纹 / 人脸，需先开启 PIN 锁屏"
                    } else {
                        "设备无可用生物识别，或系统未录入"
                    },
                    checked = security.biometricUnlock,
                    enabled = !security.busy && pinEnabled && security.biometricAvailable,
                    onCheckedChange = viewModel::onBiometricUnlockChanged,
                )
                SettingsReveal(pinEnabled) {
                    SettingsRowDivider()
                    SettingNavRow(
                        title = "修改 PIN",
                        value = "••••",
                        onClick = viewModel::startChangePin,
                    )
                }
                if (security.biometricAvailable && activity != null) {
                    SettingsRowDivider()
                    SettingNavRow(
                        title = "验证生物识别",
                        value = "测试",
                        onClick = {
                            viewModel.consumeMessage()
                            BiometricHelper.authenticate(
                                activity = activity,
                                subtitle = "验证通过后即可用于解锁应用",
                                onSuccess = { biometricMessage = "生物识别验证通过" },
                                onFailed = { reason -> biometricMessage = reason },
                            )
                        },
                    )
                }
            }

            SettingsReveal(!security.biometricAvailable) {
                SettingsSection(title = "说明") {
                    SettingValueRow(
                        title = "系统未检测到已录入的生物识别",
                        value = "可仅使用 PIN",
                    )
                }
            }

            val feedback = security.message?.takeIf { pinMode == null } ?: biometricMessage
            if (feedback != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = feedback,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth().resultEntrance(feedback)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "PIN 仅以 PBKDF2(SHA-256) 派生值保存在本机，不上传服务器；忘记 PIN 可清除应用数据后重新设置。",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
