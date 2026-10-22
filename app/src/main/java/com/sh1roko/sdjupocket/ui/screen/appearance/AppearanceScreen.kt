package com.sh1roko.sdjupocket.ui.screen.appearance

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.local.ThemeMode
import com.sh1roko.sdjupocket.ui.viewmodel.SettingsViewModel
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.Background
import top.yukonga.miuix.kmp.icon.extended.HorizontalSplit
import top.yukonga.miuix.kmp.icon.extended.Image
import top.yukonga.miuix.kmp.icon.extended.Layers
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 外观页（M10）：布局与交互对齐 KernelSU 管理器的设置页（Miuix Scaffold + Preference）。
 *
 * - Scaffold + SmallTopAppBar（返回箭头 + 标题），不再叠加应用级大标题；
 * - 顶部 TabRow 直接切「跟随系统 / 浅色 / 深色」，立即生效；
 * - 下方 Card 内用 SwitchPreference 排布顶栏/底栏效果（图标 + 说明 + 内建分隔线）；
 * - 「液态玻璃」依赖「悬浮底栏」，未开启时收起（AnimatedVisibility）。
 */
@Composable
fun AppearanceScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    viewModel: SettingsViewModel = viewModel(),
) {
    val settings by viewModel.settings.collectAsState()
    val themeModes = listOf(
        ThemeMode.System to "跟随系统",
        ThemeMode.Light to "浅色",
        ThemeMode.Dark to "深色",
    )
    val scrollBehavior = MiuixScrollBehavior()

    Scaffold(
        modifier = modifier,
        topBar = {
            SmallTopAppBar(
                title = "外观",
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = MiuixIcons.Back,
                            contentDescription = "返回",
                            tint = MiuixTheme.colorScheme.onBackground,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = innerPadding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                TabRow(
                    tabs = themeModes.map { it.second },
                    selectedTabIndex = themeModes.indexOfFirst { it.first == settings.themeMode }.coerceAtLeast(0),
                    onTabSelected = { index -> viewModel.setThemeMode(themeModes[index].first) },
                )
            }
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    SwitchPreference(
                        title = "模糊顶栏",
                        summary = "顶栏半透明磨砂，内容可从下方透出（API<31 降级为半透明）",
                        startAction = {
                            Icon(
                                imageVector = MiuixIcons.Background,
                                contentDescription = "模糊顶栏",
                                tint = MiuixTheme.colorScheme.onBackground,
                                modifier = Modifier.padding(end = 6.dp),
                            )
                        },
                        checked = settings.blurTopBar,
                        onCheckedChange = viewModel::setBlurTopBar,
                    )
                    SwitchPreference(
                        title = "模糊底栏",
                        summary = "底部导航半透明，内容可从下方透出（API<31 降级为半透明）",
                        startAction = {
                            Icon(
                                imageVector = MiuixIcons.Layers,
                                contentDescription = "模糊底栏",
                                tint = MiuixTheme.colorScheme.onBackground,
                                modifier = Modifier.padding(end = 6.dp),
                            )
                        },
                        checked = settings.blurBottomBar,
                        onCheckedChange = viewModel::setBlurBottomBar,
                    )
                    SwitchPreference(
                        title = "悬浮底栏",
                        summary = "类 Apple 风格：左右留白 + 大圆角 + 阴影",
                        startAction = {
                            Icon(
                                imageVector = MiuixIcons.HorizontalSplit,
                                contentDescription = "悬浮底栏",
                                tint = MiuixTheme.colorScheme.onBackground,
                                modifier = Modifier.padding(end = 6.dp),
                            )
                        },
                        checked = settings.floatingBottomBar,
                        onCheckedChange = viewModel::setFloatingBottomBar,
                    )
                    AnimatedVisibility(visible = settings.floatingBottomBar) {
                        SwitchPreference(
                            title = "液态玻璃效果",
                            summary = "在悬浮底栏上叠加半透明与高光描边，API<31 自动降低透明度",
                            startAction = {
                                Icon(
                                    imageVector = MiuixIcons.Image,
                                    contentDescription = "液态玻璃效果",
                                    tint = MiuixTheme.colorScheme.onBackground,
                                    modifier = Modifier.padding(end = 6.dp),
                                )
                            },
                            checked = settings.liquidGlass,
                            onCheckedChange = viewModel::setLiquidGlass,
                        )
                    }
                }
            }
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    SwitchPreference(
                        title = "预测性返回手势",
                        summary = "返回手势可预览上一页；需系统与 Manifest 同时支持",
                        startAction = {
                            Icon(
                                imageVector = MiuixIcons.Back,
                                contentDescription = "预测性返回手势",
                                tint = MiuixTheme.colorScheme.onBackground,
                                modifier = Modifier.padding(end = 6.dp),
                            )
                        },
                        checked = settings.predictiveBack,
                        onCheckedChange = viewModel::setPredictiveBack,
                    )
                }
            }
            item {
                Text(
                    text = "配色方案立即生效；顶栏 / 底栏的悬浮与模糊效果由主界面统一接线。",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }
}
