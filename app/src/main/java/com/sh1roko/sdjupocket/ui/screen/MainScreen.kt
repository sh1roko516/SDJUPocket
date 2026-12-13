package com.sh1roko.sdjupocket.ui.screen

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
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
import com.sh1roko.sdjupocket.ui.component.FloatingTopBar
import com.sh1roko.sdjupocket.ui.component.FloatingTopBarContent
import com.sh1roko.sdjupocket.ui.component.LocalCardMotion
import com.sh1roko.sdjupocket.ui.component.RefreshAction
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.pageInteraction
import com.sh1roko.sdjupocket.ui.screen.about.AboutScreen
import com.sh1roko.sdjupocket.ui.screen.campus.CampusMapScreen
import com.sh1roko.sdjupocket.ui.screen.account.AccountInfoScreen
import com.sh1roko.sdjupocket.ui.screen.card.CardScreen
import com.sh1roko.sdjupocket.ui.screen.appearance.AppearanceScreen
import com.sh1roko.sdjupocket.ui.screen.security.SecurityScreen
import com.sh1roko.sdjupocket.ui.screen.electricity.ElectricityScreen
import com.sh1roko.sdjupocket.ui.screen.electricity.WeChatAccountScreen
import com.sh1roko.sdjupocket.ui.screen.study.StudyAccountScreen
import com.sh1roko.sdjupocket.ui.screen.study.StudyScreen
import com.sh1roko.sdjupocket.ui.screen.study.StudyTab
import com.sh1roko.sdjupocket.ui.theme.TabDadaCodeIcon
import com.sh1roko.sdjupocket.ui.theme.TabMoreIcon
import com.sh1roko.sdjupocket.ui.theme.TabOverviewIcon
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import com.sh1roko.sdjupocket.ui.theme.TabStudyIcon
import com.sh1roko.sdjupocket.ui.theme.pageBackgroundColor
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
import com.sh1roko.sdjupocket.ui.util.BarBackdrops
import com.sh1roko.sdjupocket.ui.util.BarEdge
import com.sh1roko.sdjupocket.ui.util.BlurredBar
import com.sh1roko.sdjupocket.ui.util.InkContentHost
import com.sh1roko.sdjupocket.ui.util.InkBars
import com.sh1roko.sdjupocket.ui.util.LocalInkBars
import com.sh1roko.sdjupocket.ui.util.rememberBarBackdrops
import com.sh1roko.sdjupocket.ui.util.supportsInkBars
import com.sh1roko.sdjupocket.ui.util.wallpaperEdgeFade

private enum class LinkedAccount { Study, WeChat }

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
) {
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

    val pager = rememberPagerState { MainTab.entries.size }
    val selectTab: (MainTab) -> Unit = { tab ->
        scope.launch { pager.slideToTab(tab.ordinal) }
    }
    var studyTab by rememberSaveable { mutableStateOf(StudyTab.Homework) }
    var destination by rememberSaveable { mutableStateOf<Destination?>(null) }
    val tabStates = rememberSaveableStateHolder()
    val back = { destination = null }
    // Leave Back unhandled on Overview so Android can animate the task together with Launcher.
    BackHandler(enabled = destination == null && pager.currentPage != MainTab.Overview.ordinal) {
        selectTab(MainTab.Overview)
    }

    CompositionLocalProvider(LocalViewModelStoreOwner provides sessionOwner) {
        val studyViewModel: StudyViewModel = viewModel()
        AnimatedDetailPage(
            target = destination,
            isDetail = { it != null },
            modifier = modifier,
            label = "main destination",
            previousPage = { null },
            onBack = back,
        ) { page ->
            val active = page == destination
            when (page) {
                null -> HomeScreen(
                    pager = pager,
                    onSelect = selectTab,
                    onOpen = { destination = it },
                    tabStates = tabStates,
                    active = active,
                    studyViewModel = studyViewModel,
                    studyTab = studyTab,
                    onSelectStudyTab = { studyTab = it },
                    onOpenHomework = {
                        studyTab = StudyTab.Homework
                        selectTab(MainTab.Study)
                    },
                )
                Destination.Electricity -> ElectricityScreen(onBack = back, active = active)
                Destination.Card -> CardScreen(onBack = back)
                Destination.CampusMap -> CampusMapScreen(onBack = back, active = active)
                Destination.Appearance -> AppearanceScreen(onBack = back)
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
                        predictiveBackEnabled = active,
                        onBack = closeAccount,
                    ) { linked ->
                        val visible = active && linked == account
                        when (linked) {
                            LinkedAccount.Study -> StudyAccountScreen(onBack = closeAccount, viewModel = studyViewModel, active = visible)
                            LinkedAccount.WeChat -> WeChatAccountScreen(closeAccount, active = visible)
                            null -> AccountInfoScreen(
                                onBack = back,
                                onStudy = { account = LinkedAccount.Study },
                                onWeChat = { account = LinkedAccount.WeChat },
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
        }
    }
}

@Composable
private fun HomeScreen(
    pager: PagerState,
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
    val selectedIndex = pager.currentPage
    val fling = PagerDefaults.flingBehavior(
        state = pager,
        snapAnimationSpec = tween(440, easing = FastOutSlowInEasing),
    )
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
                        TopBarPages(pager) { page ->
                            FloatingTopBarContent(
                                title = stringResource(page.labelRes),
                                modifier = Modifier.fillMaxWidth().pageInteraction(active && page.ordinal == selectedIndex),
                                actions = { TopBarActions(page, studyViewModel, onOpen) },
                            )
                        }
                    }
                }
            } else {
                BlurredBar(backdrops.takeIf { blurTop }, BarEdge.Top) {
                    TopBarPages(pager) { page ->
                        SmallTopAppBar(
                            title = stringResource(page.labelRes),
                            modifier = Modifier.fillMaxWidth().pageInteraction(active && page.ordinal == selectedIndex),
                            color = Color.Transparent,
                            actions = { TopBarActions(page, studyViewModel, onOpen) },
                        )
                    }
                }
            }
        },
        bottomBar = {
            BottomBar(
                settings = settings,
                // Keep the floating indicator on its chosen target while a multi-page
                // scroll passes intermediate pages. Sync external swipes once settled.
                selectedIndex = if (floatingBottom) pager.settledPage else selectedIndex,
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
            HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxSize(),
                userScrollEnabled = active,
                flingBehavior = fling,
                beyondViewportPageCount = 1,
                key = { MainTab.entries[it].name },
            ) { index ->
                val page = MainTab.entries[index]
                val pageActive = active && index == pager.settledPage
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.widthIn(max = if (page == MainTab.Schedule) 960.dp else 720.dp).fillMaxSize()) {
                        CompositionLocalProvider(LocalCardMotion provides tabCardMotion(pager, index)) {
                            tabStates.SaveableStateProvider(page.name) {
                                when (page) {
                                    MainTab.Overview -> OverviewScreen(
                                        contentPadding = padding,
                                        scrollUnderTopBar = scrollUnderTopBar,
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
                                        scrollUnderBottomBar = floatingBottom,
                                        active = pageActive,
                                    )
                                    MainTab.Schedule -> ScheduleScreen(contentPadding = padding)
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

/** 点击远处的标签也连续滑过去，不使用 Pager 默认的跨页预跳转。 */
private suspend fun PagerState.slideToTab(page: Int) {
    scroll {
        val stride = layoutInfo.pageSize + layoutInfo.pageSpacing
        if (stride <= 0) return@scroll
        val distance = (page - currentPage - currentPageOffsetFraction) * stride
        if (distance == 0f) return@scroll
        updateTargetPage(page)
        var consumed = 0f
        animate(
            initialValue = 0f,
            targetValue = distance,
            animationSpec = tween(460 + 65 * kotlin.math.abs(page - currentPage), easing = FastOutSlowInEasing),
        ) { value, _ -> consumed += scrollBy(value - consumed) }
        updateCurrentPage(page)
    }
}

/** 页面紧跟手指；卡片用自己的弹簧稍稍滞后，松手后再收回原形。 */
@Composable
private fun tabCardMotion(pager: PagerState, page: Int): Modifier {
    val stretch by remember(pager, page) {
        derivedStateOf {
            val offset = (page - pager.currentPage - pager.currentPageOffsetFraction).coerceIn(-1f, 1f)
            offset * (1f - kotlin.math.abs(offset)) * 4f
        }
    }
    val elastic = animateFloatAsState(
        targetValue = stretch,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = 125f, visibilityThreshold = 0.005f),
        label = "tab card elasticity",
    )
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else -1f
    return Modifier.graphicsLayer {
        val amount = elastic.value.coerceIn(-1.2f, 1.2f)
        val compression = kotlin.math.abs(amount)
        translationX = amount * 18.dp.toPx() * direction
        scaleX = 1f - compression * 0.035f
        scaleY = 1f + compression * 0.022f
    }
}

/** 标题和操作与主页面同用一份滑动进度，拖动时也跟手。 */
@Composable
private fun TopBarPages(pager: PagerState, page: @Composable (MainTab) -> Unit) {
    val visiblePages by remember(pager) {
        derivedStateOf {
            val position = pager.currentPage + pager.currentPageOffsetFraction
            val first = kotlin.math.floor(position).toInt().coerceAtLeast(0)
            val last = kotlin.math.ceil(position).toInt().coerceAtMost(MainTab.entries.lastIndex)
            first..last
        }
    }
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else -1f
    Box(Modifier.fillMaxWidth().clipToBounds()) {
        for (index in visiblePages) {
            key(index) {
                Box(Modifier.fillMaxWidth().graphicsLayer {
                    translationX = (index - pager.currentPage - pager.currentPageOffsetFraction) * size.width * direction
                }) {
                    page(MainTab.entries[index])
                }
            }
        }
    }
}

/** 各主标签顶栏右侧的操作。 */
@Composable
private fun RowScope.TopBarActions(
    page: MainTab,
    studyViewModel: StudyViewModel,
    onOpen: (Destination) -> Unit,
) {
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
