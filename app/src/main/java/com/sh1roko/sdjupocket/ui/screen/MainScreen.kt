package com.sh1roko.sdjupocket.ui.screen

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.sh1roko.sdjupocket.ui.component.AnimatedDetailPage
import com.sh1roko.sdjupocket.ui.component.FloatingBottomBar
import com.sh1roko.sdjupocket.ui.component.FloatingBottomBarItem
import com.sh1roko.sdjupocket.ui.component.RefreshAction
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.pageInteraction
import com.sh1roko.sdjupocket.ui.component.slideBetweenTabs
import com.sh1roko.sdjupocket.ui.screen.about.AboutScreen
import com.sh1roko.sdjupocket.ui.screen.campus.CampusMapScreen
import com.sh1roko.sdjupocket.ui.screen.account.AccountInfoScreen
import com.sh1roko.sdjupocket.ui.screen.card.CardScreen
import com.sh1roko.sdjupocket.ui.screen.appearance.AppearanceScreen
import com.sh1roko.sdjupocket.ui.screen.security.SecurityScreen
import com.sh1roko.sdjupocket.ui.screen.electricity.ElectricityScreen
import com.sh1roko.sdjupocket.ui.screen.study.StudyAccountScreen
import com.sh1roko.sdjupocket.ui.screen.study.StudyScreen
import com.sh1roko.sdjupocket.ui.screen.study.StudyTab
import com.sh1roko.sdjupocket.ui.theme.TabDadaCodeIcon
import com.sh1roko.sdjupocket.ui.theme.TabMoreIcon
import com.sh1roko.sdjupocket.ui.theme.TabOverviewIcon
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import com.sh1roko.sdjupocket.ui.theme.TabStudyIcon
import com.sh1roko.sdjupocket.ui.theme.WallpaperSurface
import com.sh1roko.sdjupocket.ui.theme.pageBackgroundColor
import com.sh1roko.sdjupocket.ui.util.BlurredBar
import com.sh1roko.sdjupocket.ui.viewmodel.OverviewViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.SettingsViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.StudyViewModel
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
import top.yukonga.miuix.kmp.shader.isRenderEffectSupported

private enum class MainTab(@StringRes val labelRes: Int, val icon: ImageVector) {
    Overview(R.string.tab_overview, TabOverviewIcon),
    Study(R.string.tab_study, TabStudyIcon),
    Payment(R.string.tab_dada_code, TabDadaCodeIcon),
    Schedule(R.string.tab_schedule, TabScheduleIcon),
    More(R.string.tab_more, TabMoreIcon),
}

@Composable
fun MainScreen(modifier: Modifier = Modifier) {
    val auth = ServiceLocator.authRepository
    var loggedIn by remember { mutableStateOf(auth.isLoggedIn()) }
    if (!loggedIn) {
        LoginScreen(onLoggedIn = { loggedIn = true }, modifier = modifier)
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loggingOut by remember { mutableStateOf(false) }
    val application = context.applicationContext as Application
    val factory = (LocalViewModelStoreOwner.current as? HasDefaultViewModelProviderFactory)
        ?.defaultViewModelProviderFactory ?: ViewModelProvider.AndroidViewModelFactory.getInstance(application)
    val sessionOwner = remember(factory) {
        object : ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
            override val viewModelStore = ViewModelStore()
            override val defaultViewModelProviderFactory = factory
        }
    }
    DisposableEffect(sessionOwner) {
        onDispose { sessionOwner.viewModelStore.clear() }
    }

    var tab by rememberSaveable { mutableStateOf(MainTab.Overview) }
    var studyTab by rememberSaveable { mutableStateOf(StudyTab.Homework) }
    var destination by rememberSaveable { mutableStateOf<Destination?>(null) }
    val tabStates = rememberSaveableStateHolder()
    val back = { destination = null }
    BackHandler(enabled = destination != null || tab != MainTab.Overview) {
        if (destination != null) back() else tab = MainTab.Overview
    }

    CompositionLocalProvider(LocalViewModelStoreOwner provides sessionOwner) {
        val studyViewModel: StudyViewModel = viewModel()
        AnimatedDetailPage(
            target = destination,
            isDetail = { it != null },
            modifier = modifier,
            label = "main destination",
        ) { page ->
            val active = page == destination
            when (page) {
                null -> HomeScreen(
                    tab = tab,
                    onSelect = { tab = it },
                    onOpen = { destination = it },
                    tabStates = tabStates,
                    active = active,
                    studyViewModel = studyViewModel,
                    studyTab = studyTab,
                    onSelectStudyTab = { studyTab = it },
                    onOpenHomework = {
                        studyTab = StudyTab.Homework
                        tab = MainTab.Study
                    },
                )
                Destination.Electricity -> ElectricityScreen(onBack = back, active = active)
                Destination.Card -> CardScreen(onBack = back)
                Destination.CampusMap -> CampusMapScreen(onBack = back, active = active)
                Destination.Appearance -> AppearanceScreen(onBack = back)
                Destination.Security -> SecurityScreen(onBack = back, active = active)
                Destination.About -> AboutScreen(onBack = back)
                Destination.StudyAccount -> StudyAccountScreen(onBack = back, viewModel = studyViewModel, active = active)
                Destination.Account -> AccountInfoScreen(
                    onBack = back,
                    onLogout = {
                        if (!loggingOut) {
                            loggingOut = true
                            scope.launch {
                                try {
                                    val cleared = auth.logout()
                                    loggedIn = false
                                    if (!cleared) {
                                        Toast.makeText(
                                            context, "用电会话清除失败，下次打开用电设置时将重新检查", Toast.LENGTH_LONG,
                                        ).show()
                                    }
                                } finally {
                                    loggingOut = false
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun HomeScreen(
    tab: MainTab,
    onSelect: (MainTab) -> Unit,
    onOpen: (Destination) -> Unit,
    tabStates: androidx.compose.runtime.saveable.SaveableStateHolder,
    active: Boolean,
    studyViewModel: StudyViewModel,
    studyTab: StudyTab,
    onSelectStudyTab: (StudyTab) -> Unit,
    onOpenHomework: () -> Unit,
) {
    val settingsViewModel: SettingsViewModel = viewModel()
    val settings by settingsViewModel.settings.collectAsState()
    val tabTransition = updateTransition(tab, label = "main tabs")
    val backdrop = rememberLayerBackdrop()
    val canBlur = isRenderEffectSupported()
    val blurTop = canBlur && settings.blurTopBar
    val blurBottom = canBlur && !settings.floatingBottomBar && settings.blurBottomBar
    val useGlass = canBlur && settings.floatingBottomBar && settings.liquidGlass
    val captureBackdrop = blurTop || blurBottom || useGlass

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = pageBackgroundColor(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            BlurredBar(backdrop.takeIf { blurTop }) {
                tabTransition.AnimatedContent(
                    modifier = Modifier.fillMaxWidth().clipToBounds(),
                    transitionSpec = { slideBetweenTabs(targetState.ordinal > initialState.ordinal) },
                ) { page ->
                    SmallTopAppBar(
                        title = stringResource(page.labelRes),
                        modifier = Modifier.fillMaxWidth().pageInteraction(active && page == tab),
                        color = if (blurTop) Color.Transparent else pageBackgroundColor(),
                        actions = {
                            when (page) {
                                MainTab.Overview -> {
                                    val overview: OverviewViewModel = viewModel()
                                    val state by overview.uiState.collectAsState()
                                    val studyState by studyViewModel.state.collectAsState()
                                    RefreshAction(refreshing = state.loading || studyState.refreshing) {
                                        overview.refresh()
                                        studyViewModel.refresh()
                                    }
                                }
                                MainTab.Schedule -> {
                                    val schedule: ScheduleViewModel = viewModel()
                                    val state by schedule.uiState.collectAsState()
                                    RefreshAction(refreshing = state.loading || state.refreshing) { schedule.load(true) }
                                }
                                MainTab.Study -> {
                                    val studyState by studyViewModel.state.collectAsState()
                                    TopBarAction(
                                        label = if (studyState.refreshing) "刷新中" else "刷新",
                                        enabled = studyState.connected && !studyState.refreshing,
                                        onClick = studyViewModel::refresh,
                                    )
                                    TopBarAction("账号") { onOpen(Destination.StudyAccount) }
                                }
                                else -> Unit
                            }
                        },
                    )
                }
            }
        },
        bottomBar = {
            BottomBar(
                settings = settings,
                selectedIndex = tab.ordinal,
                onSelected = { onSelect(MainTab.entries[it]) },
                backdrop = backdrop,
                blurBottom = blurBottom,
                useGlass = useGlass,
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize()
                .then(if (captureBackdrop) Modifier.layerBackdrop(backdrop) else Modifier),
            contentAlignment = Alignment.TopCenter,
        ) {
            if (captureBackdrop) WallpaperSurface(Modifier.matchParentSize())
            tabTransition.AnimatedContent(
                modifier = Modifier.fillMaxSize().clipToBounds(),
                transitionSpec = { slideBetweenTabs(targetState.ordinal > initialState.ordinal) },
            ) { page ->
                val pageActive = active && page == tab
                Box(Modifier.fillMaxSize().pageInteraction(pageActive), contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.widthIn(max = if (page == MainTab.Schedule) 960.dp else 720.dp).fillMaxSize()) {
                        tabStates.SaveableStateProvider(page.name) {
                            when (page) {
                                MainTab.Overview -> OverviewScreen(
                                    contentPadding = padding,
                                    scrollUnderTopBar = blurTop,
                                    onOpenSchedule = { onSelect(MainTab.Schedule) },
                                    onOpenHomework = onOpenHomework,
                                    onOpenElectricity = { onOpen(Destination.Electricity) },
                                    onOpenCard = { onOpen(Destination.Card) },
                                    studyViewModel = studyViewModel,
                                )
                                MainTab.Study -> StudyScreen(
                                    contentPadding = padding,
                                    viewModel = studyViewModel,
                                    tab = studyTab,
                                    onSelectTab = onSelectStudyTab,
                                    onOpenAccount = { onOpen(Destination.StudyAccount) },
                                )
                                MainTab.Payment -> DadaCodeScreen(
                                    contentPadding = padding,
                                    scrollUnderBottomBar = settings.floatingBottomBar,
                                    active = pageActive,
                                )
                                MainTab.Schedule -> ScheduleScreen(contentPadding = padding)
                                MainTab.More -> MoreScreen(
                                    contentPadding = padding,
                                    scrollUnderTopBar = blurTop,
                                    onOpen = onOpen,
                                )
                            }
                        }
                    }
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
    backdrop: LayerBackdrop,
    blurBottom: Boolean,
    useGlass: Boolean,
) {
    when {
        settings.floatingBottomBar -> {
            Box(
                modifier = Modifier.fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                contentAlignment = Alignment.BottomCenter,
            ) {
                FloatingBottomBar(
                    modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
                    selectedIndex = selectedIndex,
                    onSelected = onSelected,
                    backdrop = backdrop,
                    tabsCount = MainTab.entries.size,
                    isBlurEnabled = useGlass,
                ) { activateTab ->
                    MainTab.entries.forEachIndexed { index, tab ->
                        FloatingBottomBarItem(
                            selected = selectedIndex == index,
                            onClick = { activateTab(index) },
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

        blurBottom -> BlurredBar(backdrop) {
            NavigationBar(color = Color.Transparent) {
                MainTab.entries.forEachIndexed { index, tab ->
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
            MainTab.entries.forEachIndexed { index, tab ->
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
