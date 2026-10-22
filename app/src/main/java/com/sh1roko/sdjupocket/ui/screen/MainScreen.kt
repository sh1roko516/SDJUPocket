package com.sh1roko.sdjupocket.ui.screen

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.R
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.ui.component.FloatingBottomBar
import com.sh1roko.sdjupocket.ui.component.FloatingBottomBarItem
import com.sh1roko.sdjupocket.ui.util.BlurredBar
import com.sh1roko.sdjupocket.ui.util.rememberBlurBackdrop
import com.sh1roko.sdjupocket.ui.viewmodel.SettingsViewModel
import com.sh1roko.sdjupocket.ui.screen.card.CardScreen
import com.sh1roko.sdjupocket.ui.screen.electricity.ElectricityScreen
import com.sh1roko.sdjupocket.ui.theme.TabDadaCodeIcon
import com.sh1roko.sdjupocket.ui.theme.TabMoreIcon
import com.sh1roko.sdjupocket.ui.theme.TabOverviewIcon
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 底部 4 个 tab 的定义。icon 不带状态，选中态由 NavigationBarItem 着色。 */
private data class MainTab(
    @StringRes val labelRes: Int,
    val icon: ImageVector,
)

private val MainTabs = listOf(
    MainTab(R.string.tab_overview, TabOverviewIcon),
    MainTab(R.string.tab_dada_code, TabDadaCodeIcon),
    MainTab(R.string.tab_schedule, TabScheduleIcon),
    MainTab(R.string.tab_more, TabMoreIcon),
)

/**
 * 应用根界面（M1）：
 * - 未登录 -> 登录页
 * - 已登录 -> 主界面（顶部标题 + 底部 4 tab）
 * tab 切换目前用 rememberSaveable 的 Int 状态，后续换 Navigation 时替换 [HomeScreen] 里的 when 即可。
 */
@Composable
fun MainScreen(modifier: Modifier = Modifier) {
    var loggedIn by rememberSaveable { mutableStateOf(ServiceLocator.authRepository.isLoggedIn()) }

    if (!loggedIn) {
        LoginScreen(
            onLoggedIn = { loggedIn = true },
            modifier = modifier,
        )
    } else {
        // tab 状态上提到这里：进入二级页面再返回时不会丢失当前 tab
        var selectedTab by rememberSaveable { mutableIntStateOf(0) }
        var route by rememberSaveable { mutableStateOf("") }
        if (route.isNotEmpty()) {
            BackHandler { route = "" }
            when (route) {
                ElectricRoute -> ElectricityScreen(onBack = { route = "" }, modifier = modifier)
                CardRoute -> CardScreen(onBack = { route = "" }, modifier = modifier)
                AppearanceRoute -> com.sh1roko.sdjupocket.ui.screen.appearance.AppearanceScreen(
                    onBack = { route = "" },
                    modifier = modifier,
                )
            }
        } else {
            HomeScreen(
                modifier = modifier,
                selectedTab = selectedTab,
                onSelectedTabChange = { selectedTab = it },
                onLogout = {
                    ServiceLocator.authRepository.logout()
                    loggedIn = false
                },
                onOpenElectricity = { route = ElectricRoute },
                onOpenCard = { route = CardRoute },
                onOpenAppearance = { route = AppearanceRoute },
            )
        }
    }
}

private const val ElectricRoute = "electricity"
private const val CardRoute = "card"
private const val AppearanceRoute = "appearance"

@Composable
private fun HomeScreen(
    modifier: Modifier = Modifier,
    selectedTab: Int,
    onSelectedTabChange: (Int) -> Unit,
    onLogout: () -> Unit,
    onOpenElectricity: () -> Unit,
    onOpenCard: () -> Unit,
    onOpenAppearance: () -> Unit,
) {
    val settingsViewModel: SettingsViewModel = viewModel()
    val settings by settingsViewModel.settings.collectAsState()

    val blurBackdrop = rememberBlurBackdrop(
        settings.blurTopBar || settings.blurBottomBar || (settings.floatingBottomBar && settings.liquidGlass),
    )
    val surfaceColor = MiuixTheme.colorScheme.surface
    val contentBackdrop = rememberLayerBackdrop {
        drawRect(surfaceColor)
        drawContent()
    }
    val appTitle = stringResource(R.string.app_name)
    val density = LocalDensity.current
    var measuredTopBar by remember { mutableStateOf(0.dp) }

    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            when {
                settings.floatingBottomBar -> {
                    val navBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    val bottomPadding = if (navBarInset != 0.dp) 8.dp + navBarInset else 28.dp
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        FloatingBottomBar(
                            modifier = Modifier.padding(start = 28.dp, end = 28.dp, bottom = bottomPadding),
                            selectedIndex = selectedTab,
                            onSelected = onSelectedTabChange,
                            backdrop = contentBackdrop,
                            tabsCount = MainTabs.size,
                            isBlurEnabled = settings.liquidGlass,
                        ) { activateTab ->
                            MainTabs.forEachIndexed { index, tab ->
                                FloatingBottomBarItem(
                                    selected = selectedTab == index,
                                    onClick = { activateTab(index) },
                                    modifier = Modifier.defaultMinSize(minWidth = 76.dp),
                                ) {
                                    Icon(
                                        imageVector = tab.icon,
                                        contentDescription = stringResource(tab.labelRes),
                                    )
                                    Text(
                                        text = stringResource(tab.labelRes),
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }

                settings.blurBottomBar -> BlurredBar(blurBackdrop) {
                    NavigationBar(
                        color = if (blurBackdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface,
                    ) {
                        MainTabs.forEachIndexed { index, tab ->
                            NavigationBarItem(
                                selected = selectedTab == index,
                                onClick = { onSelectedTabChange(index) },
                                icon = tab.icon,
                                label = stringResource(tab.labelRes),
                            )
                        }
                    }
                }

                else -> NavigationBar {
                    MainTabs.forEachIndexed { index, tab ->
                        NavigationBarItem(
                            selected = selectedTab == index,
                            onClick = { onSelectedTabChange(index) },
                            icon = tab.icon,
                            label = stringResource(tab.labelRes),
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            // content starts at screen top so it can scroll under the top bar overlay
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = innerPadding.calculateBottomPadding())
                    .then(if (blurBackdrop != null) Modifier.layerBackdrop(blurBackdrop) else Modifier)
                    .then(
                        if (settings.floatingBottomBar && settings.liquidGlass) {
                            Modifier.layerBackdrop(contentBackdrop)
                        } else {
                            Modifier
                        },
                    ),
            ) {
                when (selectedTab) {
                    0 -> OverviewScreen(
                        contentTopInset = measuredTopBar,
                        onOpenSchedule = { onSelectedTabChange(2) },
                        onOpenElectricity = onOpenElectricity,
                        onOpenCard = onOpenCard,
                    )
                    1 -> DadaCodeScreen(contentTopInset = measuredTopBar)
                    2 -> ScheduleScreen(contentTopInset = measuredTopBar)
                    else -> MoreScreen(
                        contentTopInset = measuredTopBar,
                        onLogout = onLogout,
                        onOpenElectricity = onOpenElectricity,
                        onOpenCard = onOpenCard,
                        onOpenAppearance = onOpenAppearance,
                    )
                }
            }

            // top bar overlay (blur has real content behind it while scrolling)
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .onSizeChanged {
                        measuredTopBar = with(density) { it.height.toDp() }
                    },
            ) {
                if (settings.blurTopBar) {
                    BlurredBar(blurBackdrop) {
                        SmallTopAppBar(title = appTitle, color = Color.Transparent)
                    }
                } else {
                    SmallTopAppBar(title = appTitle)
                }
            }
        }
    }
}
