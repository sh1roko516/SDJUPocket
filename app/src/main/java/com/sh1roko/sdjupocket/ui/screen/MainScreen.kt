package com.sh1roko.sdjupocket.ui.screen

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModelProvider
import android.app.Application
import com.sh1roko.sdjupocket.R
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.ui.component.FloatingBottomBar
import com.sh1roko.sdjupocket.ui.component.FloatingBottomBarItem
import com.sh1roko.sdjupocket.ui.screen.about.AboutScreen
import com.sh1roko.sdjupocket.ui.screen.account.AccountInfoScreen
import com.sh1roko.sdjupocket.ui.screen.card.CardScreen
import com.sh1roko.sdjupocket.ui.screen.security.SecurityScreen
import com.sh1roko.sdjupocket.ui.screen.electricity.ElectricityScreen
import com.sh1roko.sdjupocket.ui.theme.TabDadaCodeIcon
import com.sh1roko.sdjupocket.ui.theme.TabMoreIcon
import com.sh1roko.sdjupocket.ui.theme.TabOverviewIcon
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import com.sh1roko.sdjupocket.ui.util.BlurredBar
import com.sh1roko.sdjupocket.ui.util.rememberBlurBackdrop
import com.sh1roko.sdjupocket.ui.viewmodel.SettingsViewModel
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme

/** 底部 4 个 tab。 */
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
 * 根界面：
 * - 未登录 -> 登录页；
 * - 已登录 -> 二级路由页 or 主界面（KernelSU 结构：外层 Scaffold 只管底栏 + HorizontalPager 切页 + 顶栏 overlay）。
 */
@Composable
fun MainScreen(modifier: Modifier = Modifier) {
    var loggedIn by remember { mutableStateOf(ServiceLocator.authRepository.isLoggedIn()) }
    val sessionScope = rememberCoroutineScope()
    val context = LocalContext.current
    var loggingOut by remember { mutableStateOf(false) }
    fun logout() {
        if (loggingOut) return
        loggingOut = true
        sessionScope.launch {
            try {
                val cleared = ServiceLocator.authRepository.logout()
                loggedIn = false
                if (!cleared) {
                    Toast.makeText(context, "用电登录会话清除失败，请重新打开应用后重试", Toast.LENGTH_LONG).show()
                }
            } finally {
                loggingOut = false
            }
        }
    }

    if (!loggedIn) {
        LoginScreen(onLoggedIn = { loggedIn = true }, modifier = modifier)
    } else {
        // Login-scoped state must not survive a switch to another campus account.
        val parentOwner = LocalViewModelStoreOwner.current
        val application = context.applicationContext as Application
        val dadaOwner = remember(parentOwner, application) {
            object : ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
                override val viewModelStore = ViewModelStore()
                override val defaultViewModelProviderFactory =
                    (parentOwner as? HasDefaultViewModelProviderFactory)?.defaultViewModelProviderFactory
                        ?: ViewModelProvider.AndroidViewModelFactory.getInstance(application)
            }
        }
        DisposableEffect(dadaOwner) {
            onDispose { dadaOwner.viewModelStore.clear() }
        }
        // pager 状态提到路由之上：从二级页返回时能回到进入前的 tab，而不是回概览
        val pagerState = rememberPagerState(pageCount = { MainTabs.size })
        var route by rememberSaveable { mutableStateOf("") }
        CompositionLocalProvider(LocalViewModelStoreOwner provides dadaOwner) {
        if (route.isNotEmpty()) {
            BackHandler { route = "" }
            when (route) {
                ElectricRoute -> ElectricityScreen(onBack = { route = "" }, modifier = modifier)
                CardRoute -> CardScreen(onBack = { route = "" }, modifier = modifier)
                AppearanceRoute -> com.sh1roko.sdjupocket.ui.screen.appearance.AppearanceScreen(
                    onBack = { route = "" },
                    modifier = modifier,
                )
                SecurityRoute -> SecurityScreen(onBack = { route = "" }, modifier = modifier)
                AboutRoute -> AboutScreen(onBack = { route = "" }, modifier = modifier)
                AccountRoute -> AccountInfoScreen(
                    onBack = { route = "" },
                    onLogout = {
                        logout()
                    },
                    modifier = modifier,
                )
            }
        } else {
            HomeScreen(
                modifier = modifier,
                pagerState = pagerState,
                onLogout = {
                    logout()
                },
                onOpenElectricity = { route = ElectricRoute },
                onOpenCard = { route = CardRoute },
                onOpenAppearance = { route = AppearanceRoute },
                onOpenSecurity = { route = SecurityRoute },
                onOpenAbout = { route = AboutRoute },
                onOpenAccount = { route = AccountRoute },
                dadaOwner = dadaOwner,
            )
        }
        }
    }
}

private const val ElectricRoute = "electricity"
private const val CardRoute = "card"
private const val AppearanceRoute = "appearance"
private const val SecurityRoute = "security"
private const val AboutRoute = "about"
private const val AccountRoute = "account"

@Composable
private fun HomeScreen(
    modifier: Modifier = Modifier,
    pagerState: androidx.compose.foundation.pager.PagerState,
    onLogout: () -> Unit,
    onOpenElectricity: () -> Unit,
    onOpenCard: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenSecurity: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenAccount: () -> Unit,
    dadaOwner: ViewModelStoreOwner,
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

    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var measuredTopBar by remember { mutableStateOf(0.dp) }

    BackHandler(enabled = pagerState.currentPage != 0) {
        scope.launch { pagerState.animateScrollToPage(0) }
    }

    fun selectTab(index: Int) {
        if (index != pagerState.currentPage) {
            scope.launch { pagerState.animateScrollToPage(index) }
        }
    }

    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            BottomBar(
                settings = settings,
                selectedIndex = pagerState.currentPage,
                onSelected = ::selectTab,
                blurBackdrop = blurBackdrop,
                contentBackdrop = contentBackdrop,
            )
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            // 内容铺满整屏：顶栏/底栏都是 overlay，内容从它们下面穿过（KernelSU 的做法）。
            // 底栏高度通过 contentPadding 传给页面内滚动容器，最后一项不会被遮住。
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (blurBackdrop != null) Modifier.layerBackdrop(blurBackdrop) else Modifier)
                    .then(
                        if (settings.floatingBottomBar && settings.liquidGlass) {
                            Modifier.layerBackdrop(contentBackdrop)
                        } else {
                            Modifier
                        },
                    ),
            ) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    val pad = PaddingValues(
                        top = measuredTopBar,
                        bottom = innerPadding.calculateBottomPadding(),
                    )
                    when (page) {
                        0 -> OverviewScreen(
                            contentPadding = pad,
                            onOpenSchedule = { selectTab(2) },
                            onOpenElectricity = onOpenElectricity,
                            onOpenCard = onOpenCard,
                        )
                        1 -> DadaCodeScreen(
                            contentPadding = pad,
                            active = pagerState.settledPage == 1,
                            viewModel = viewModel(viewModelStoreOwner = dadaOwner),
                        )
                        2 -> ScheduleScreen(contentPadding = pad)
                        else -> MoreScreen(
                            contentPadding = pad,
                            onLogout = onLogout,
                            onOpenElectricity = onOpenElectricity,
                            onOpenCard = onOpenCard,
                            onOpenAppearance = onOpenAppearance,
                            onOpenSecurity = onOpenSecurity,
                            onOpenAbout = onOpenAbout,
                            onOpenAccount = onOpenAccount,
                        )
                    }
                }
            }

            // top bar overlay
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .onSizeChanged { measuredTopBar = with(density) { it.height.toDp() } },
            ) {
                if (settings.blurTopBar) {
                    BlurredBar(blurBackdrop) {
                        SmallTopAppBar(
                            title = stringResource(MainTabs[pagerState.currentPage].labelRes),
                            color = Color.Transparent,
                        )
                    }
                } else {
                    SmallTopAppBar(title = stringResource(MainTabs[pagerState.currentPage].labelRes))
                }
            }
        }
    }
}

/** 底栏：普通 NavigationBar（可毛玻璃）或 KernelSU 同款悬浮液态玻璃栏。 */
@Composable
private fun BottomBar(
    settings: com.sh1roko.sdjupocket.data.local.UserSettings,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    blurBackdrop: LayerBackdrop?,
    contentBackdrop: LayerBackdrop,
) {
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
                    selectedIndex = selectedIndex,
                    onSelected = onSelected,
                    backdrop = contentBackdrop,
                    tabsCount = MainTabs.size,
                    isBlurEnabled = settings.liquidGlass,
                ) { activateTab ->
                    MainTabs.forEachIndexed { index, tab ->
                        FloatingBottomBarItem(
                            selected = selectedIndex == index,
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
            NavigationBar(color = if (blurBackdrop != null) Color.Transparent else colorScheme.surface) {
                MainTabs.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selectedIndex == index,
                        onClick = { onSelected(index) },
                        icon = tab.icon,
                        label = stringResource(tab.labelRes),
                    )
                }
            }
        }

        else -> NavigationBar {
            MainTabs.forEachIndexed { index, tab ->
                NavigationBarItem(
                    selected = selectedIndex == index,
                    onClick = { onSelected(index) },
                    icon = tab.icon,
                    label = stringResource(tab.labelRes),
                )
            }
        }
    }
}
