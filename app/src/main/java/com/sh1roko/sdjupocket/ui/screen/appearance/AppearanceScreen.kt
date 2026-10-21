package com.sh1roko.sdjupocket.ui.screen.appearance

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.local.ThemeMode
import com.sh1roko.sdjupocket.ui.component.SettingChoiceRow
import com.sh1roko.sdjupocket.ui.component.SettingSwitchRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.SubPageScaffold
import com.sh1roko.sdjupocket.ui.viewmodel.SettingsViewModel
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 外观页：
 * - 配色方案（跟随系统 / 浅色 / 深色）—— 直接驱动 SdjupocketTheme 的 MiuixTheme colorScheme；
 * - 模糊顶栏 / 模糊底栏 / 悬浮底栏 / 液态玻璃 —— 持久化 + 提供 MainScreen 接线用的组件；
 * - 预测性返回手势 —— 持久化，Manifest 开关由 lead 接线后真正生效。
 */
@Composable
fun AppearanceScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    viewModel: SettingsViewModel = viewModel(),
) {
    val settings by viewModel.settings.collectAsState()

    SubPageScaffold(title = "外观", onBack = onBack, modifier = modifier) {
        SettingsSection(title = "配色方案") {
            SettingChoiceRow(
                title = "跟随系统",
                subtitle = "随系统深色模式自动切换",
                selected = settings.themeMode == ThemeMode.System,
                onClick = { viewModel.setThemeMode(ThemeMode.System) },
            )
            SettingsRowDivider()
            SettingChoiceRow(
                title = "浅色",
                selected = settings.themeMode == ThemeMode.Light,
                onClick = { viewModel.setThemeMode(ThemeMode.Light) },
            )
            SettingsRowDivider()
            SettingChoiceRow(
                title = "深色",
                selected = settings.themeMode == ThemeMode.Dark,
                onClick = { viewModel.setThemeMode(ThemeMode.Dark) },
            )
        }

        SettingsSection(title = "顶栏与底栏") {
            SettingSwitchRow(
                title = "模糊顶栏",
                subtitle = "顶栏半透明磨砂，内容可从下方透出（API<31 降级为半透明）",
                checked = settings.blurTopBar,
                onCheckedChange = viewModel::setBlurTopBar,
            )
            SettingsRowDivider()
            SettingSwitchRow(
                title = "模糊底栏",
                subtitle = "底部导航半透明，内容可从下方透出（API<31 降级为半透明）",
                checked = settings.blurBottomBar,
                onCheckedChange = viewModel::setBlurBottomBar,
            )
            SettingsRowDivider()
            SettingSwitchRow(
                title = "悬浮底栏",
                subtitle = "类 Apple 风格：左右留白 + 大圆角 + 阴影",
                checked = settings.floatingBottomBar,
                onCheckedChange = viewModel::setFloatingBottomBar,
            )
            SettingsRowDivider()
            SettingSwitchRow(
                title = "液态玻璃效果",
                subtitle = if (settings.floatingBottomBar) {
                    "在悬浮底栏上叠加半透明与高光描边，API<31 自动降低透明度"
                } else {
                    "需先开启「悬浮底栏」"
                },
                checked = settings.liquidGlass,
                enabled = settings.floatingBottomBar,
                onCheckedChange = viewModel::setLiquidGlass,
            )
        }

        SettingsSection(title = "手势") {
            SettingSwitchRow(
                title = "预测性返回手势",
                subtitle = "返回手势可预览上一页；需系统与 Manifest 同时支持",
                checked = settings.predictiveBack,
                onCheckedChange = viewModel::setPredictiveBack,
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "配色方案立即生效；顶栏 / 底栏的悬浮与模糊效果需要主界面接线（组件已在 ui/component 提供）。",
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Spacer(modifier = Modifier.height(24.dp))
    }
}
