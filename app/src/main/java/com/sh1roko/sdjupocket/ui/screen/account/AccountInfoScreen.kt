package com.sh1roko.sdjupocket.ui.screen.account

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.ui.component.SettingActionRow
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.ui.component.SettingValueRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.SubPageScaffold
import com.sh1roko.sdjupocket.ui.component.confirmAction
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 登录信息页：展示当前会话的姓名 / 学号 / 会话状态，并提供退出登录。
 * 退出动作复用 MainScreen 传入的 onLogout（清除会话、凭据与运行时；本地缓存按账号保留）。
 */
@Composable
fun AccountInfoScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    onStudy: () -> Unit,
    onWeChat: (() -> Unit)?,
    onTaobao: () -> Unit,
    onLogout: () -> Unit = {},
) {
    val authRepository = ServiceLocator.authRepository
    val userName = authRepository.userName
    val loginName = authRepository.loginName
    val loggedIn = authRepository.isLoggedIn()

    SubPageScaffold(title = "登录信息", onBack = onBack, modifier = modifier) {
        SettingsSection(title = "账号") {
            SettingValueRow(
                title = "姓名",
                value = userName.ifEmpty { "未获取" },
            )
            SettingsRowDivider()
            SettingValueRow(
                title = "学号",
                value = loginName.ifEmpty { "未登录" },
            )
            SettingsRowDivider()
            SettingValueRow(
                title = "会话状态",
                value = if (loggedIn) "已登录" else "已失效 / 未登录",
            )
        }

        SettingsSection(title = "关联账号") {
            SettingNavRow("学习通账号", subtitle = "作业与考试", onClick = onStudy)
            if (onWeChat != null) {
                SettingsRowDivider()
                SettingNavRow("微信小程序账号", subtitle = "宿舍用电与达达码", onClick = onWeChat)
            }
            SettingsRowDivider()
            SettingNavRow("淘宝账号", subtitle = "菜鸟驿站", onClick = onTaobao)
        }

        SettingsSection(title = "会话") {
            SettingValueRow(
                title = "登录方式",
                value = "学校统一认证",
            )
            SettingsRowDivider()
            SettingActionRow(
                title = "退出校园账号",
                trailingText = "退出",
                danger = true,
                onClick = confirmAction(
                    "退出校园账号？",
                    "将清除本机登录凭据及关联账号的会话。课表、用电和消费记录会保留，重新登录同一账号后可查看。",
                    "退出", onLogout,
                ),
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "更换关联账号时，请在上方对应的账号页操作。",
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Spacer(modifier = Modifier.height(24.dp))
    }
}
