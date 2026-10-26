package com.sh1roko.sdjupocket.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.local.ThemeMode
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.SubPageScaffold
import com.sh1roko.sdjupocket.ui.screen.about.AboutScreen
import com.sh1roko.sdjupocket.ui.screen.account.AccountInfoScreen
import com.sh1roko.sdjupocket.ui.screen.appearance.AppearanceScreen
import com.sh1roko.sdjupocket.ui.screen.security.SecurityScreen
import com.sh1roko.sdjupocket.ui.viewmodel.SettingsViewModel
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 更多页内部的子页面（本页自己维护，避免动 MainScreen 的 tab 结构）。 */
private enum class MorePage {
    Home,
    Appearance,
    Security,
    About,
    Account,
    DormitoryPower,
    CampusCard,
}

private fun ThemeMode.labelText(): String = when (this) {
    ThemeMode.System -> "跟随系统"
    ThemeMode.Light -> "浅色"
    ThemeMode.Dark -> "深色"
}

/**
 * 更多页（M3）：
 * 1) 生活服务：宿舍用电 / 校园卡（数据接入中，先给页面骨架）；
 * 2) 外观：配色方案、模糊顶栏/底栏、悬浮底栏、液态玻璃、预测性返回；
 * 3) 账号：登录信息（姓名 / 学号 / 会话 / 退出）、安全（PIN + 生物识别）、关于。
 *
 * 子页面用内部状态切换 + BackHandler，不依赖 Navigation，也不改 MainScreen。
 */
@Composable
fun MoreScreen(
    modifier: Modifier = Modifier,
    onLogout: () -> Unit = {},
    /** 宿舍用电真实页面入口（由 MainScreen 传入；为 null 时退化为本页占位骨架）。 */
    onOpenElectricity: (() -> Unit)? = null,
    /** 校园卡真实页面入口（同上）。 */
    onOpenCard: (() -> Unit)? = null,
    /** 外观设置真实页面入口（由 MainScreen 传入，走全屏二级页，避免保留顶部「口袋电机」标题）。 */
    onOpenAppearance: (() -> Unit)? = null,
    /** 账号信息 / 安全 / 关于：都走全屏二级页（无底栏）。 */
    onOpenAccount: (() -> Unit)? = null,
    onOpenSecurity: (() -> Unit)? = null,
    onOpenAbout: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(),
    settingsViewModel: SettingsViewModel = viewModel(),
) {
    val settings by settingsViewModel.settings.collectAsState()
    var pageName by rememberSaveable { mutableStateOf(MorePage.Home.name) }
    val page = runCatching { MorePage.valueOf(pageName) }.getOrDefault(MorePage.Home)
    val goHome = { pageName = MorePage.Home.name }

    BackHandler(enabled = page != MorePage.Home, onBack = goHome)

    val authRepository = ServiceLocator.authRepository
    val loggedIn = authRepository.isLoggedIn()
    val displayName = if (loggedIn) {
        authRepository.userName.ifEmpty { authRepository.loginName }.ifEmpty { "未命名" }
    } else {
        "未登录"
    }

    when (page) {
        MorePage.Home -> Column(
            modifier = modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(top = 4.dp),
            verticalArrangement = Arrangement.Top,
        ) {
            Spacer(modifier = Modifier.height(contentPadding.calculateTopPadding()))
            SettingsSection(title = "生活服务") {
                SettingNavRow(
                    title = "宿舍用电",
                    subtitle = if (onOpenElectricity != null) {
                        "电费余额与充值记录"
                    } else {
                        "电费余额与充值记录 · 数据接入中"
                    },
                    onClick = {
                        val open = onOpenElectricity
                        if (open != null) open() else pageName = MorePage.DormitoryPower.name
                    },
                )
                SettingsRowDivider()
                SettingNavRow(
                    title = "校园卡",
                    subtitle = if (onOpenCard != null) {
                        "余额与交易明细"
                    } else {
                        "余额与交易明细 · 数据接入中"
                    },
                    onClick = {
                        val open = onOpenCard
                        if (open != null) open() else pageName = MorePage.CampusCard.name
                    },
                )
            }

            SettingsSection(title = "外观") {
                SettingNavRow(
                    title = "外观设置",
                    subtitle = "配色方案、模糊顶栏/底栏、悬浮底栏、液态玻璃",
                    value = settings.themeMode.labelText(),
                    onClick = {
                        val open = onOpenAppearance
                        if (open != null) open() else pageName = MorePage.Appearance.name
                    },
                )
            }

            SettingsSection(title = "账号") {
                SettingNavRow(
                    title = displayName,
                    subtitle = if (loggedIn) {
                        "学号 " + authRepository.loginName
                    } else {
                        "点击查看登录信息"
                    },
                    onClick = {
                        val open = onOpenAccount
                        if (open != null) open() else pageName = MorePage.Account.name
                    },
                )
                SettingsRowDivider()
                SettingNavRow(
                    title = "安全",
                    subtitle = "PIN 锁屏、生物识别解锁",
                    onClick = {
                        val open = onOpenSecurity
                        if (open != null) open() else pageName = MorePage.Security.name
                    },
                )
                SettingsRowDivider()
                SettingNavRow(
                    title = "关于",
                    subtitle = "版本、开源仓库、数据来源与免责声明",
                    onClick = {
                        val open = onOpenAbout
                        if (open != null) open() else pageName = MorePage.About.name
                    },
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "口袋电机 · 非官方客户端",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(contentPadding.calculateBottomPadding()))
        }

        MorePage.Appearance -> AppearanceScreen(
            onBack = goHome,
            viewModel = settingsViewModel,
        )

        MorePage.Security -> SecurityScreen(
            modifier = modifier,
            onBack = goHome,
            viewModel = settingsViewModel,
        )

        MorePage.About -> AboutScreen(modifier = modifier, onBack = goHome)

        MorePage.Account -> AccountInfoScreen(
            modifier = modifier,
            onBack = goHome,
            onLogout = onLogout,
        )

        MorePage.DormitoryPower -> MorePlaceholderPage(
            title = "宿舍用电",
            subtitle = "电费余额 / 充值记录数据接入中，敬请期待",
            modifier = modifier,
            onBack = goHome,
        )

        MorePage.CampusCard -> MorePlaceholderPage(
            title = "校园卡",
            subtitle = "校园卡余额 / 交易明细数据接入中，敬请期待",
            modifier = modifier,
            onBack = goHome,
        )
    }
}

/** 生活服务占位页（数据源待定）。 */
@Composable
private fun MorePlaceholderPage(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
) {
    SubPageScaffold(title = title, onBack = onBack, modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 80.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = subtitle,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}