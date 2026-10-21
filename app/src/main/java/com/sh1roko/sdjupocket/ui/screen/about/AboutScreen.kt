package com.sh1roko.sdjupocket.ui.screen.about

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.BuildConfig
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.ui.component.SettingValueRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.SubPageScaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val REPO_URL = "https://github.com/sh1roko516/SDJUPocket"

/** 关于页：版本、仓库、作者、许可、数据来源、免责声明。 */
@Composable
fun AboutScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
) {
    val context = LocalContext.current
    val version = BuildConfig.VERSION_NAME + if (BuildConfig.DEBUG) " (debug)" else ""

    SubPageScaffold(title = "关于", onBack = onBack, modifier = modifier) {
        SettingsSection(title = "应用信息") {
            SettingValueRow(title = "应用名", value = "口袋电机")
            SettingsRowDivider()
            SettingValueRow(title = "版本", value = version)
            SettingsRowDivider()
            SettingValueRow(title = "包名", value = BuildConfig.APPLICATION_ID)
        }

        SettingsSection(title = "开源") {
            SettingNavRow(
                title = "GitHub 仓库",
                subtitle = REPO_URL,
                value = "",
                onClick = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL)))
                    }
                },
            )
            SettingsRowDivider()
            SettingValueRow(title = "作者", value = "sh123roko")
            SettingsRowDivider()
            SettingValueRow(title = "许可", value = "MIT License")
        }

        SettingsSection(title = "数据来源") {
            SettingValueRow(title = "统一认证 / 融合门户", value = "上海电机学院")
            SettingsRowDivider()
            SettingValueRow(title = "教务系统", value = "EAMS")
            SettingsRowDivider()
            SettingValueRow(title = "校园卡 / 达达码", value = "融合门户")
        }

        SettingsSection(title = "免责声明") {
            Text(
                text = "本应用为第三方非官方客户端，与上海电机学院官方无关；校园数据仅用于个人查询，请勿用于商业用途。" +
                    "数据以学校系统为准，应用不对查询结果的准确性、时效性作任何担保。",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}
