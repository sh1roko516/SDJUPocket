package com.sh1roko.sdjupocket.ui.screen

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import com.sh1roko.sdjupocket.ui.component.slideBetweenTabs
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import com.sh1roko.sdjupocket.ui.component.LocalBarGravity
import com.sh1roko.sdjupocket.ui.component.rememberQuantizedGravityAngle
import com.sh1roko.sdjupocket.ui.component.FloatingBottomBar
import com.sh1roko.sdjupocket.ui.component.FloatingBottomBarItem
import com.sh1roko.sdjupocket.ui.component.FloatingTopBar
import com.sh1roko.sdjupocket.ui.component.FloatingTopBarContent
import com.sh1roko.sdjupocket.ui.component.RefreshAction
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.pageInteraction
import com.sh1roko.sdjupocket.ui.screen.about.AboutScreen
import com.sh1roko.sdjupocket.ui.screen.campus.CampusMapScreen
import com.sh1roko.sdjupocket.ui.screen.academic.AcademicScreen
import com.sh1roko.sdjupocket.ui.screen.account.AccountInfoScreen
import com.sh1roko.sdjupocket.ui.screen.card.CardScreen
import com.sh1roko.sdjupocket.ui.screen.appearance.AppearanceScreen
import com.sh1roko.sdjupocket.ui.screen.security.SecurityScreen
import com.sh1roko.sdjupocket.ui.screen.electricity.ElectricityScreen
import com.sh1roko.sdjupocket.ui.screen.electricity.WeChatAccountScreen
import com.sh1roko.sdjupocket.ui.screen.study.StudyAccountScreen
import com.sh1roko.sdjupocket.ui.screen.station.StationScreen
import com.sh1roko.sdjupocket.ui.screen.station.TaobaoAccountScreen
import com.sh1roko.sdjupocket.ui.screen.study.StudyScreen
import com.sh1roko.sdjupocket.ui.screen.study.StudyTab
import com.sh1roko.sdjupocket.ui.theme.TabDadaCodeIcon
import com.sh1roko.sdjupocket.ui.theme.TabMoreIcon
import com.sh1roko.sdjupocket.ui.theme.TabOverviewIcon
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import com.sh1roko.sdjupocket.ui.theme.TabStudyIcon
import com.sh1roko.sdjupocket.ui.theme.pageBackgroundColor
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.ui.viewmodel.AcademicViewModel
import com.sh1roko.sdjupocket.ui.screen.station.StationCountModel
import com.sh1roko.sdjupocket.ui.viewmodel.OverviewViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleViewModel
import com.sh1roko.sdjupocket.data.local.CampusDataChanges
import com.sh1roko.sdjupocket.widget.WidgetKind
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
import com.sh1roko.sdjupocket.ui.util.BarBackdrops
import com.sh1roko.sdjupocket.ui.util.BarEdge
import com.sh1roko.sdjupocket.ui.util.BlurredBar
import com.sh1roko.sdjupocket.ui.util.InkContentHost
import com.sh1roko.sdjupocket.ui.util.InkBars
import com.sh1roko.sdjupocket.ui.util.LocalInkBars
import com.sh1roko.sdjupocket.ui.util.rememberBarBackdrops
import com.sh1roko.sdjupocket.ui.util.supportsInkBars
import com.sh1roko.sdjupocket.ui.util.wallpaperEdgeFade

internal enum class Destination {
    Electricity, Card, CampusMap, Station, Appearance, Account, Backup, Security, About, StudyAccount, ScheduleCalendar, ScheduleRules,
    ExamsAndGrades, TrainingPlan, Notices, Seats, OverviewSettings, DadaStyle, Widgets,
}

private enum class LinkedAccount { Study, WeChat, Taobao }

private enum class MainTab(@StringRes val labelRes: Int, val icon: ImageVector) {
    Overview(R.string.tab_overview, TabOverviewIcon),
    Study(R.string.tab_study, TabStudyIcon),
    Payment(R.string.tab_dada_code, TabDadaCodeIcon),
    Schedule(R.string.tab_schedule, TabScheduleIcon),
    More(R.string.tab_more, TabMoreIcon),
}

@Composable
internal fun MainScreen(
    modifier: Modifier = Modifier,
    widgetRequest: WidgetKind? = null,
    onWidgetHandled: () -> Unit = {},
) {
    var loggedIn by remember { mutableStateOf(ServiceLocator.sessionStore.isLoggedIn) }
    var loggingOut by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    if (loggingOut) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("正在退出登录…")
        }
        return
    }
    if (!loggedIn) {
        LoginScreen(onLoggedIn = { loggedIn = true }, modifier = modifier)
        return
    }

    val context = LocalContext.current
    val application = context.applicationContext as Application
    val factory = (LocalViewModelStoreOwner.current as? HasDefaultViewModelProviderFactory)
        ?.defaultViewModelProviderFactory ?: ViewModelProvider.AndroidViewModelFactory.getInstance(application)
    val backup = remember { BackupState() }
    var dataRevision by rememberSaveable { mutableIntStateOf(0) }
    val sessionOwner = remember(factory, dataRevision) {
        object : ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
            override val viewModelStore = ViewModelStore()
            override val defaultViewModelProviderFactory = factory
        }
    }
    DisposableEffect(sessionOwner) {
        onDispose { sessionOwner.viewModelStore.clear() }
    }

    var selectedTab by rememberSaveable { mutableStateOf(MainTab.Overview) }
    val selectTab: (MainTab) -> Unit = { selectedTab = it }
    var studyTab by rememberSaveable { mutableStateOf(StudyTab.Homework) }
    var destination by rememberSaveable { mutableStateOf<Destination?>(null) }
    var cellKey by rememberSaveable { mutableStateOf<String?>(null) }
    val back = { destination = null }
    LaunchedEffect(widgetRequest, backup.busy, sessionOwner) {
        val request = widgetRequest ?: return@LaunchedEffect
        if (backup.busy) return@LaunchedEffect
        if (request == WidgetKind.Power) {
            destination = Destination.Electricity
        } else {
            destination = null
            ViewModelProvider(sessionOwner)[ScheduleViewModel::class.java].showToday()
            selectedTab = MainTab.Schedule
        }
        onWidgetHandled()
    }
    CompositionLocalProvider(LocalViewModelStoreOwner provides sessionOwner) {
        val studyViewModel: StudyViewModel = viewModel()
        AnimatedDetailPage(
            target = destination,
            isDetail = { it != null },
            modifier = modifier,
            label = "main destination",
            active = !backup.busy,
            retainBase = true,
            previousPage = { null },
            onBack = back,
        ) { page ->
            val active = page == destination
            when (page) {
                null -> key(dataRevision) {
                    HomeScreen(
                        selectedTab = selectedTab,
                        onSelect = selectTab,
                        onOpen = {
                            if (it == Destination.ScheduleRules) cellKey = null
                            destination = it
                        },
                        onOpenCell = {
                            cellKey = it
                            destination = Destination.ScheduleRules
                        },
                        onOpenCalendar = { destination = Destination.ScheduleCalendar },
                        active = active,
                        studyViewModel = studyViewModel,
                        studyTab = studyTab,
                        onSelectStudyTab = { studyTab = it },
                        onOpenHomework = {
                            studyTab = StudyTab.Homework
                            selectTab(MainTab.Study)
                        },
                    )
                }
                Destination.ScheduleRules -> key(cellKey) { ScheduleRulesScreen(cellKey, active, back) }
                Destination.ScheduleCalendar -> {
                    val schedule: ScheduleViewModel = viewModel()
                    val state by schedule.uiState.collectAsState()
                    ScheduleCalendarScreen(
                        state = state,
                        selectedWeek = state.requestedWeek ?: schedule.visibleWeek,
                        onSelectTerm = schedule::selectTerm,
                        retry = { schedule.load(true) },
                        onBack = back,
                        onSelectWeek = { week ->
                            schedule.requestWeek(week)
                            back()
                        },
                    )
                }
                Destination.ExamsAndGrades -> AcademicScreen(plan = false, onBack = back)
                Destination.DadaStyle -> DadaStyleScreen(back)
                Destination.Notices -> NoticeScreen(active, back)
                Destination.Seats -> SeatScreen(active, back)
                Destination.TrainingPlan -> AcademicScreen(plan = true, onBack = back)
                Destination.Electricity -> ElectricityScreen(onBack = back, active = active)
                Destination.Card -> CardScreen(onBack = back)
                Destination.CampusMap -> CampusMapScreen(onBack = back, active = active)
                Destination.Station -> StationScreen(onBack = back, active = active)
                Destination.Widgets -> WidgetGalleryScreen(onBack = back, active = active)
                Destination.OverviewSettings -> OverviewSettingsScreen(onBack = back)
                Destination.Appearance -> AppearanceScreen(onBack = back)
                Destination.Backup -> BackupScreen(back, backup) {
                    dataRevision++
                    CampusDataChanges.notifyChanged()
                }
                Destination.Security -> SecurityScreen(onBack = back, active = active)
                Destination.About -> AboutScreen(onBack = back)
                Destination.StudyAccount -> StudyAccountScreen(onBack = back, viewModel = studyViewModel, active = active)
                Destination.Account -> {
                    var account by rememberSaveable { mutableStateOf<LinkedAccount?>(null) }
                    val closeAccount = { account = null }
                    AnimatedDetailPage(
                        target = account,
                        isDetail = { it != null },
                        label = "linked account",
                        previousPage = { null },
                        active = active,
                        onBack = closeAccount,
                    ) { linked ->
                        val visible = active && linked == account
                        when (linked) {
                            LinkedAccount.Study -> StudyAccountScreen(onBack = closeAccount, viewModel = studyViewModel, active = visible)
                            LinkedAccount.WeChat -> WeChatAccountScreen(closeAccount, active = visible)
                            LinkedAccount.Taobao -> TaobaoAccountScreen(closeAccount, active = visible)
                            null -> AccountInfoScreen(
                                onBack = back,
                                onStudy = { account = LinkedAccount.Study },
                                onWeChat = { account = LinkedAccount.WeChat },
                                onTaobao = { account = LinkedAccount.Taobao },
                                onLogout = {
                                    if (!loggingOut) {
                                        loggingOut = true
                                        scope.launch {
                                            try {
                                                val cleared = ServiceLocator.authRepository.logout()
                                                if (!cleared) {
                                                    Toast.makeText(
                                                        context, "已退出登录，部分本地会话清理失败", Toast.LENGTH_LONG,
                                                    ).show()
                                                }
                                            } finally {
                                                loggedIn = false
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
        }
    }
}

@Composable
private fun HomeScreen(
    selectedTab: MainTab,
    onSelect: (MainTab) -> Unit,
    onOpen: (Destination) -> Unit,
    onOpenCalendar: () -> Unit,
    onOpenCell: (String) -> Unit,
    active: Boolean,
    studyViewModel: StudyViewModel,
    studyTab: StudyTab,
    onSelectStudyTab: (StudyTab) -> Unit,
    onOpenHomework: () -> Unit,
) {
    val tabStates = rememberSaveableStateHolder()
    val sessionOwner = checkNotNull(LocalViewModelStoreOwner.current)
    val settingsViewModel: SettingsViewModel = viewModel()
    val settings by settingsViewModel.settings.collectAsState()
    val selectedIndex = selectedTab.ordinal
    val canBlur = supportsInkBars
    // 顶栏和底栏各自在「模糊」「悬浮」里二选一，没被选中的开关保留但不生效。
    val floatingTop = settings.floatingTopBar
    val floatingBottom = settings.floatingBottomBar
    val blurTop = canBlur && !floatingTop && settings.blurTopBar
    val blurBottom = canBlur && !floatingBottom && settings.blurBottomBar
    val useGlass = canBlur && settings.liquidGlass && (floatingTop || floatingBottom)
    val backdrops = rememberBarBackdrops(ink = blurTop || blurBottom, glass = useGlass)
    val scrollUnderTopBar = blurTop || floatingTop
    val topInsets = WindowInsets.statusBars.union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    val bottomInsets = WindowInsets.navigationBars.union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    val density = LocalDensity.current
    val topInset = with(density) { topInsets.getTop(this).toDp() }
    val bottomInset = with(density) { bottomInsets.getBottom(this).toDp() }
    val topFade = if (floatingTop) {
        Modifier.wallpaperEdgeFade(
            edge = BarEdge.Top,
            depth = maxOf(42.dp, topInset + 12.dp),
            solidDepth = topInset * 0.6f,
        )
    } else {
        Modifier
    }
    val bottomFade = if (floatingBottom) {
        Modifier.wallpaperEdgeFade(
            edge = BarEdge.Bottom,
            depth = maxOf(42.dp, bottomInset + 12.dp),
            solidDepth = bottomInset * 0.5f,
        )
    } else {
        Modifier
    }

    val gravity = if (useGlass) rememberQuantizedGravityAngle() else null
    CompositionLocalProvider(LocalBarGravity provides gravity) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = pageBackgroundColor(),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                if (floatingTop) {
                    Box(
                        modifier = Modifier.fillMaxWidth()
                            .windowInsetsPadding(topInsets)
                            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
                    ) {
                        FloatingTopBar(
                            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
                            backdrop = backdrops?.glass,
                            isBlurEnabled = useGlass,
                        ) {
                            TabTransition(selectedTab) { page ->
                                FloatingTopBarContent(
                                    title = stringResource(page.labelRes),
                                    modifier = Modifier.fillMaxWidth().pageInteraction(active && page.ordinal == selectedIndex),
                                    actions = { TopBarActions(page, studyViewModel, onOpen, settings.overview.visible) },
                                )
                            }
                        }
                    }
                } else {
                    BlurredBar(backdrops.takeIf { blurTop }, BarEdge.Top) {
                        TabTransition(selectedTab) { page ->
                            SmallTopAppBar(
                                title = stringResource(page.labelRes),
                                modifier = Modifier.fillMaxWidth().pageInteraction(active && page.ordinal == selectedIndex),
                                color = Color.Transparent,
                                actions = { TopBarActions(page, studyViewModel, onOpen, settings.overview.visible) },
                            )
                        }
                    }
                }
            },
            bottomBar = {
                BottomBar(
                    settings = settings,
                    selectedIndex = selectedIndex,
                    onSelected = { onSelect(MainTab.entries[it]) },
                    ink = backdrops.takeIf { blurBottom },
                    glass = backdrops?.glass,
                    blurBottom = blurBottom,
                    useGlass = useGlass,
                    floatingInsets = bottomInsets,
                )
            },
        ) { padding ->
            CompositionLocalProvider(
                LocalInkBars provides InkBars(top = scrollUnderTopBar, bottom = blurBottom || floatingBottom),
            ) {
                InkContentHost(backdrops, modifier = topFade.then(bottomFade)) {
                    // Only the system back gesture previews Overview. Horizontal drags
                    // remain available to the timetable and other child controls.
                    AnimatedDetailPage(
                        target = selectedTab,
                        isDetail = { it != MainTab.Overview },
                        label = "bottom tab content",
                        active = active,
                        tabs = MainTab.entries,
                        retainTab = { it != MainTab.Payment },
                        previousPage = { MainTab.Overview },
                        onBack = { onSelect(MainTab.Overview) },
                    ) { page ->
                        val pageActive = active && page == selectedTab
                        Box(Modifier.fillMaxSize().pageInteraction(pageActive), contentAlignment = Alignment.TopCenter) {
                            // 课表的壁纸采样层需要完整视口，网格宽度由课表页限制。
                            val width = if (page == MainTab.Schedule) Modifier else Modifier.widthIn(max = 720.dp)
                            Box(width.fillMaxSize()) {
                                tabStates.SaveableStateProvider(page.name) {
                                    when (page) {
                                        MainTab.Overview -> OverviewScreen(
                                            active = pageActive,
                                            contentPadding = padding,
                                            scrollUnderTopBar = scrollUnderTopBar,
                                            layout = settings.overview,
                                            onOpen = onOpen,
                                            onOpenSchedule = {
                                                // Only create the schedule VM when the shortcut is actually tapped.
                                                ViewModelProvider(sessionOwner)[ScheduleViewModel::class.java].showToday()
                                                onSelect(MainTab.Schedule)
                                            },
                                            onOpenHomework = onOpenHomework,
                                            onOpenElectricity = { onOpen(Destination.Electricity) },
                                            onOpenCard = { onOpen(Destination.Card) },
                                            studyViewModel = studyViewModel,
                                        )
                                        MainTab.Study -> StudyScreen(
                                            active = pageActive,
                                            contentPadding = padding,
                                            viewModel = studyViewModel,
                                            tab = studyTab,
                                            onSelectTab = onSelectStudyTab,
                                            onOpenAccount = { onOpen(Destination.StudyAccount) },
                                        )
                                        MainTab.Payment -> DadaCodeScreen(
                                            custom = settings.dada,
                                            contentPadding = padding,
                                            scrollUnderBottomBar = floatingBottom,
                                            active = pageActive,
                                        )
                                        MainTab.Schedule -> ScheduleScreen(
                                            active = pageActive,
                                            contentPadding = padding,
                                            onOpenCalendar = onOpenCalendar,
                                            onOpenCell = onOpenCell,
                                        )
                                        MainTab.More -> MoreScreen(
                                            contentPadding = padding,
                                            scrollUnderTopBar = scrollUnderTopBar,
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
    }
}

@Composable
private fun TabTransition(selectedTab: MainTab, content: @Composable (MainTab) -> Unit) {
    AnimatedContent(
        targetState = selectedTab,
        transitionSpec = { slideBetweenTabs(targetState.ordinal > initialState.ordinal) },
        label = "bottom tab",
    ) { page -> content(page) }
}

/** 各主标签顶栏右侧的操作。 */
@Composable
private fun RowScope.TopBarActions(
    page: MainTab,
    studyViewModel: StudyViewModel,
    onOpen: (Destination) -> Unit,
    cards: List<OverviewItem>,
) {
    when (page) {
        MainTab.Overview -> {
            val overview: OverviewViewModel = viewModel()
            val state by overview.uiState.collectAsState()
            val studyState by studyViewModel.state.collectAsState()
            val academic: AcademicViewModel = viewModel()
            val exams by academic.exams.collectAsState()
            val plan by academic.plan.collectAsState()
            val station: StationCountModel = viewModel()
            val refreshing = state.loading ||
                (OverviewItem.Homework in cards && studyState.refreshing) ||
                (OverviewItem.Exams in cards && exams.loading) || (OverviewItem.Plan in cards && plan.loading)
            RefreshAction(refreshing) {
                overview.refresh(cards)
                if (OverviewItem.Homework in cards) studyViewModel.refresh()
                if (OverviewItem.Exams in cards) academic.loadExams()
                if (OverviewItem.Plan in cards) academic.loadPlan()
                if (OverviewItem.Station in cards) station.refresh()
            }
        }
        MainTab.Payment -> TopBarAction("自定义") { onOpen(Destination.DadaStyle) }
        MainTab.Schedule -> {
            val schedule: ScheduleViewModel = viewModel()
            val state by schedule.uiState.collectAsState()
            RefreshAction(refreshing = state.loading || state.refreshing) { schedule.load(true) }
            TopBarAction("规则", enabled = state.loaded && state.rulesReady) { onOpen(Destination.ScheduleRules) }
        }
        MainTab.Study -> {
            val studyState by studyViewModel.state.collectAsState()
            RefreshAction(
                refreshing = studyState.refreshing,
                enabled = studyState.connected && !studyState.accountBusy,
                onClick = studyViewModel::refresh,
            )
            TopBarAction("账号") { onOpen(Destination.StudyAccount) }
        }
        else -> Unit
    }
}

/** 底栏：普通 NavigationBar（可毛玻璃）或 KernelSU 同款悬浮液态玻璃栏。 */
@Composable
private fun BottomBar(
    settings: com.sh1roko.sdjupocket.data.local.UserSettings,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    ink: BarBackdrops?,
    glass: LayerBackdrop?,
    blurBottom: Boolean,
    useGlass: Boolean,
    floatingInsets: WindowInsets,
) {
    when {
        settings.floatingBottomBar -> {
            Box(
                modifier = Modifier.fillMaxWidth()
                    .windowInsetsPadding(floatingInsets)
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                contentAlignment = Alignment.BottomCenter,
            ) {
                FloatingBottomBar(
                    modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
                    selectedIndex = selectedIndex,
                    onSelected = onSelected,
                    backdrop = glass,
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

        blurBottom -> BlurredBar(ink, BarEdge.Bottom) {
            NavigationBar(color = Color.Transparent, showDivider = false) {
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
