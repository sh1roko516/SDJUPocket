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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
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
import com.sh1roko.sdjupocket.di.NoticeBinding
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.school.SchoolSources
import com.sh1roko.sdjupocket.di.nextLocalCourse
import com.sh1roko.sdjupocket.di.localCourseWeek
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.modules.TabInput
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.rememberAcademicFactory
import com.sh1roko.sdjupocket.modules.rememberScheduleFactory
import com.sh1roko.sdjupocket.modules.rememberSchoolKey
import com.sh1roko.sdjupocket.modules.studyModel
import com.sh1roko.sdjupocket.modules.summarySource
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
import com.sh1roko.sdjupocket.ui.screen.account.AccountInfoScreen
import com.sh1roko.sdjupocket.ui.screen.appearance.AppearanceScreen
import com.sh1roko.sdjupocket.ui.screen.security.SecurityScreen
import com.sh1roko.sdjupocket.ui.screen.electricity.WeChatAccountScreen
import com.sh1roko.sdjupocket.ui.screen.study.StudyAccountScreen
import com.sh1roko.sdjupocket.ui.screen.station.TaobaoAccountScreen
import com.sh1roko.sdjupocket.ui.theme.TabDadaCodeIcon
import com.sh1roko.sdjupocket.ui.theme.TabMoreIcon
import com.sh1roko.sdjupocket.ui.theme.TabOverviewIcon
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import com.sh1roko.sdjupocket.ui.theme.TabStudyIcon
import com.sh1roko.sdjupocket.ui.theme.pageBackgroundColor
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.ui.viewmodel.OverviewViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleViewModel
import com.sh1roko.sdjupocket.EntryTarget
import com.sh1roko.sdjupocket.scheduleEntryDate
import java.time.LocalDate
import com.sh1roko.sdjupocket.automation.ReminderCoordinator
import com.sh1roko.sdjupocket.ui.viewmodel.SettingsViewModel
import kotlinx.coroutines.launch
import com.sh1roko.sdjupocket.extensions.PluginChange
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.ui.component.LoadingHint
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.sh1roko.sdjupocket.workspace.Workspace
import com.sh1roko.sdjupocket.workspace.WorkspaceState
import com.sh1roko.sdjupocket.workspace.WorkspaceStore
import com.sh1roko.sdjupocket.workspace.StarterResult
import com.sh1roko.sdjupocket.ui.viewmodel.LoginViewModel
import kotlinx.coroutines.flow.first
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
    Electricity, Card, CampusMap, Station, Appearance, Account, Backup, Security, About, StudyAccount, ScheduleCalendar, ScheduleRules, ScheduleSources,
    ExamsAndGrades, TrainingPlan, Notices, Seats, OverviewSettings, QuickPayment, DadaStyle, Widgets, Modules, Plugins, Reminders, PluginPage,
}

// A payment shortcut is a one-time visit. Recreating the activity must never reopen the code.
private val detailSaver = Saver<Destination?, Destination>(
    save = { it?.takeUnless { page -> page == Destination.QuickPayment } },
    restore = { it.takeUnless { page -> page == Destination.QuickPayment } },
)

private enum class LinkedAccount { Study, WeChat, Taobao }

internal enum class MainTab(@StringRes val labelRes: Int, val icon: ImageVector) {
    Overview(R.string.tab_overview, TabOverviewIcon),
    Study(R.string.tab_study, TabStudyIcon),
    Payment(R.string.tab_dada_code, TabDadaCodeIcon),
    Schedule(R.string.tab_schedule, TabScheduleIcon),
    More(R.string.tab_more, TabMoreIcon),
}

@Composable
internal fun MainScreen(
    modifier: Modifier = Modifier,
    entryRequest: EntryTarget? = null,
    onEntryHandled: () -> Unit = {},
    recovery: Boolean = false,
    entryDate: LocalDate? = null,
) {
    val store = ServiceLocator.sessionStore
    val initialWindow = viewModel<StartWindow>()
    val login = viewModel<LoginViewModel>()
    var loggingOut by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    if (loggingOut) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("正在退出登录…")
        }
    }
    val context = LocalContext.current
    AccountContent(
        accounts = store.accounts,
        // Load the module registry and layout on the same IO pass as session admission.
        // AccountContent checks the generation again before publishing the window.
        admittedOwner = { expected ->
            store.admittedWindow(expected)?.let { identity ->
                val modules = ServiceLocator.modules
                if (modules.current.enabled(Builtin.Electricity)) ServiceLocator.readElectricityRoom()
                // On rotation the identity can already be published while login is finishing.
                login.uiState.first { !it.loading }
                if (store.generation != expected) return@let null
                val choice = initialWindow.pending?.takeIf { it.generation == expected && !recovery }
                val workspaces = ServiceLocator.workspaces
                val opening = if (choice?.layout == null) workspaces.open(identity.owner, null) else {
                    // An old login can be invalidated while waiting for the workspace store.
                    try {
                        store.accounts.commit(expected) { workspaces.open(identity.owner, choice.layout) }
                    } catch (_: kotlinx.coroutines.CancellationException) {
                        return@let null
                    }
                }
                SignedInWindow(
                    identity.owner, identity.restorationId, modules, opening.flow, opening.result, choice?.destination,
                )
            }
        },
        windowKey = { it.restorationKey },
        login = { admit ->
            StartFlow(modifier, recovery, onEntryHandled, initialWindow, admit)
        },
        exiting = loggingOut,
    ) { generation, window ->
        LaunchedEffect(window) {
            initialWindow.pending = null
            login.resetInputs(generation, generation)
            val message = when (window.starter) {
                StarterResult.Existing -> "已保留此账号的原有布局，可在更多的工作区中调整"
                StarterResult.MemoryOnly -> "本次已应用布局，但未能保存。请检查可用空间。"
                else -> null
            }
            if (message != null) Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
        key(recovery) {
            SignedInScreen(modifier, entryRequest, entryDate, onEntryHandled, recovery, window, generation) {
                if (!loggingOut && generation == store.generation) {
                    loggingOut = true
                    scope.launch {
                        try {
                            if (!ServiceLocator.authRepository.logout(generation)) {
                                Toast.makeText(context, "已退出登录，部分本地会话清理失败", Toast.LENGTH_LONG).show()
                            }
                        } finally {
                            loggingOut = false
                        }
                    }
                }
            }
        }
    }
}

private class SignedInWindow(
    val account: String,
    restorationId: String,
    val modules: com.sh1roko.sdjupocket.modules.ModuleStore,
    val workspaces: StateFlow<WorkspaceState>,
    val starter: StarterResult,
    val landing: Destination?,
) {
    val restorationKey = WorkspaceStore.storageKey(account) + "/" + restorationId

    // The module publication always follows the school announcement. Keep the previous
    // composition (including unrelated editors) until the next complete pair is available.
    val screens = modules.state.mapNotNull(::resolve)

    fun resolve(snapshot: ModuleSnapshot): WindowModules? {
        val school = ServiceLocator.schoolChanges.value
        if (snapshot !== modules.current || !school.current()) return null
        val notice = if (snapshot.enabled(Builtin.Notice)) {
            try {
                ServiceLocator.notices.current()
            } catch (_: kotlinx.coroutines.CancellationException) {
                return null
            }
        } else null
        if (snapshot !== modules.current || !school.current()) return null
        return WindowModules(snapshot, school, notice)
    }
}

private data class WindowModules(
    val modules: ModuleSnapshot,
    val school: SchoolSources.Visit<*>,
    val notice: NoticeBinding?,
)

@Composable
private fun SignedInScreen(
    modifier: Modifier,
    entryRequest: EntryTarget?,
    entryDate: LocalDate?,
    onEntryHandled: () -> Unit,
    recovery: Boolean,
    window: SignedInWindow,
    generation: Long,
    onLogout: () -> Unit,
) {
    val context = LocalContext.current
    val application = context.applicationContext as Application
    val factory = (LocalViewModelStoreOwner.current as? HasDefaultViewModelProviderFactory)
        ?.defaultViewModelProviderFactory ?: ViewModelProvider.AndroidViewModelFactory.getInstance(application)
    val initial = remember(window) { window.resolve(window.modules.state.value) }
    val (modules, school, binding) = window.screens.collectAsState(initial).value ?: return
    val noticeBinding = remember(binding?.reader) { binding }
    val schoolKey = rememberSchoolKey(school)
    val backup = remember(school) { BackupState() }
    var dataRevision by rememberSaveable { mutableIntStateOf(0) }
    val account = window.account
    val moduleStore = window.modules
    val session = ServiceLocator.sessionStore
    val workspaces = ServiceLocator.workspaces
    val workspaceState = window.workspaces.collectAsState().value
    val workspace = if (recovery) remember { WorkspaceState.migrate().active } else workspaceState.active
    val currentWorkspace = remember(window, generation, recovery, workspace, modules, school) {
        {
            school.current() && session.generation == generation && session.loginName == account &&
                moduleStore.current === modules &&
                (recovery || window.workspaces.value.active == workspace)
        }
    }
    val configured = remember(workspace.tabs, modules) {
        workspace.availableTabs(modules).mapNotNull { modules.resolveTab(it)?.let(MainTab::valueOf) }
    }
    val start = remember(workspace, modules) {
        MainTab.valueOf(checkNotNull(modules.resolveTab(workspace.safeStart(modules))))
    }
    // A permitted shortcut can open a tab the user removed without permanently restoring it.
    // Saving a page's own display settings must not close a temporarily opened tab.
    var transientTab by rememberSaveable(workspace.id, workspace.tabs, workspace.start) { mutableStateOf<MainTab?>(null) }
    val tabs = remember(configured, transientTab, modules) {
        val extra = transientTab
        if (extra == null || extra in configured || !modules.allowsTab(extra.name)) configured
        else configured + extra
    }
    // Retire school-bound readers and editors together. Unrelated modules keep their state.
    // Academic columns consume per-section restore versions. Preserve the version they saw
    // before import, or returning from backup would issue a new online refresh over the restore.
    val owners = Builtin.entries.map { owner ->
        val revision = if (owner == Builtin.Academic) 0 else dataRevision
        val activation = modules.activation(owner)
        val creator = when (owner) {
            Builtin.ScheduleView -> key(schoolKey) { rememberScheduleFactory(activation, revision) }
            Builtin.Academic -> rememberAcademicFactory(school, generation, activation)
            else -> factory
        }
        val identity = when (owner) {
            Builtin.Notice -> noticeBinding ?: activation
            Builtin.ScheduleView, Builtin.ScheduleData -> remember(activation, school) { Any() }
            else -> activation
        }
        rememberStore(creator, revision, identity)
    }
    val stores = remember(factory, dataRevision, modules, noticeBinding, school) {
        Builtin.entries.associateWith { owners[it.ordinal] }
    }
    val sessionOwner = stores.getValue(Builtin.Host)
    val scheduleOwner = stores.getValue(Builtin.ScheduleView)

    var selectedTab by rememberSaveable(workspace.id, workspace.start) { mutableStateOf(start) }
    val sections = MainTab.entries.associateWith { tab ->
        key(tab) { rememberSaveable { mutableStateOf<String?>(null) } }
    }
    var destination by rememberSaveable(stateSaver = detailSaver) {
        mutableStateOf(if (recovery) Destination.OverviewSettings else window.landing)
    }
    var restoreOnOpen by rememberSaveable { mutableStateOf(!recovery && window.landing == Destination.Backup) }
    LaunchedEffect(destination) {
        if (destination != Destination.Backup) restoreOnOpen = false
    }
    var pageId by rememberSaveable { mutableStateOf<String?>(null) }
    var pageDigest by rememberSaveable { mutableStateOf<String?>(null) }
    var managedDigest by rememberSaveable { mutableStateOf<String?>(null) }
    var managedInstance by rememberSaveable(workspace.id) { mutableStateOf<String?>(null) }
    var guardWorkspace by remember { mutableStateOf(false) }
    var guardReminder by remember(school) { mutableStateOf(false) }
    var savingSource by remember(school) { mutableStateOf(false) }
    var savingPlugin by remember { mutableStateOf(false) }
    var cellKey by key(schoolKey) { rememberSaveable { mutableStateOf<String?>(null) } }
    // A payment visit is bound to its activation. Even if a paused window misses a
    // disable/re-enable cycle, the old shortcut must not fetch a new code.
    var paymentVisit by remember(modules.activation(Builtin.Payment), school, workspace.id, dataRevision) {
        mutableStateOf(false)
    }
    val back = {
        paymentVisit = false
        destination = null
    }
    val effectiveTab = selectedTab.takeIf { it in tabs } ?: start
    val route = destination?.takeIf(modules::allows)?.takeUnless { it == Destination.QuickPayment && !paymentVisit }
    fun explainDisabled(owner: Builtin) {
        if (!modules.supported(owner)) {
            Toast.makeText(context, "当前学校暂未提供该服务", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(context, "对应组件已停用，可在内置组件中启用", Toast.LENGTH_SHORT).show()
        destination = Destination.Modules
    }
    // A dated shortcut must land on its actual week, even with a current-week-only extension.
    var forceGrid by key(schoolKey, workspace.id, workspace.scheduleView) {
        rememberSaveable { mutableStateOf(false) }
    }
    fun selectTab(tab: MainTab, dated: Boolean = false) {
        if (moduleStore.current !== modules) return
        if (!modules.allowsTab(tab.name)) return explainDisabled(modules.tabOwner(tab.name))
        if (tab == MainTab.Schedule) forceGrid = dated
        transientTab = tab.takeUnless { it in configured }
        selectedTab = tab
    }
    fun open(page: Destination) {
        if (moduleStore.current !== modules) return
        if (!modules.allows(page)) return explainDisabled(modules.owner(page))
        if (page == Destination.ScheduleRules) cellKey = null
        if (page == Destination.Plugins) {
            managedDigest = null
            managedInstance = null
        }
        paymentVisit = page == Destination.QuickPayment
        destination = page
    }
    LaunchedEffect(modules, tabs, paymentVisit) {
        val target = destination
        if (target != null && target == window.landing && !modules.allows(target)) {
            explainDisabled(modules.owner(target))
        }
        if (selectedTab !in tabs) {
            transientTab = null
            selectedTab = start
        }
        if (destination?.let { !modules.allows(it) || (it == Destination.QuickPayment && !paymentVisit) } == true) {
            cellKey = null
            back()
        }
    }
    // Reading a catalog verifies its archives. A built-in-only home never needs that work.
    // Recovery allows explicit management only and never renders third-party cards.
    val managePlugins = route == Destination.Plugins
    val needsPlugins = managePlugins || (!recovery &&
        (route == Destination.OverviewSettings || route == Destination.PluginPage || effectiveTab == MainTab.More ||
            route == Destination.ScheduleSources || route == Destination.ScheduleCalendar ||
            route == Destination.ExamsAndGrades ||
            (effectiveTab == MainTab.Schedule && workspace.scheduleView != null) ||
            remember(workspace) { workspace.usesPlugins() }))
    var readFailure by remember { mutableStateOf(false) }
    // Keep the first observed flow in this signed-in window. Dropping it mid-transition
    // removes the tail of More and forces its scroll position back to the built-in rows.
    var observed by remember(generation) { mutableStateOf<StateFlow<PluginState>?>(null) }
    LaunchedEffect(generation, needsPlugins, managePlugins) {
        if (needsPlugins && (observed == null || managePlugins)) {
            readFailure = false
            try {
                observed = withContext(Dispatchers.IO) { ServiceLocator.plugins.observe(account) }
            } catch (_: IllegalArgumentException) {
                observed = null
                readFailure = true
            }
        }
    }
    val installed = if (recovery && !managePlugins) null else observed
    val catalog = installed?.collectAsState()?.value
    val extensions = remember(catalog, recovery, generation, dataRevision, school) {
        if (recovery || catalog == null) PluginSurface() else PluginSurface(
            state = catalog,
            currentModules = { moduleStore.current },
            nextCourse = { now -> nextLocalCourse(account, generation, school, now) },
            week = { today -> localCourseWeek(account, generation, school, today) },
            zone = ServiceLocator.schoolCalendar.zone,
        ) {
            school.current() && installed.value === catalog && session.isLoggedIn &&
                session.generation == generation && session.loginName == account
        }
    }
    fun openPluginPage(page: PluginPageBinding) {
        if (recovery || destination != null || !extensions.canOpen(page) || moduleStore.current !== modules) return
        pageId = page.spec.id
        pageDigest = page.install.pkg.sha256
        open(Destination.PluginPage)
    }
    fun managePlugin(binding: CardBinding, instance: String) {
        if (recovery || destination != null || effectiveTab != MainTab.Overview || !extensions.current() ||
            extensions.cards[binding.card.id] !== binding.origin || window.workspaces.value !== workspaceState
        ) return
        open(Destination.Plugins)
        if (destination == Destination.Plugins) {
            managedDigest = binding.install.pkg.sha256
            managedInstance = instance
        }
    }
    suspend fun applyPluginChange(expected: PluginState, change: PluginChange) = withContext(Dispatchers.IO) {
        ServiceLocator.plugins.change(account, expected, change) { publish ->
            session.accounts.commit(generation) {
                require(session.loginName == account) { "当前账号已变更" }
                publish()
            }
        }
    }
    suspend fun saveWorkspace(next: WorkspaceState, fromPlugin: Boolean = false): Boolean =
        withContext(Dispatchers.IO) {
            session.accounts.commit(generation) {
                moduleStore.current === modules && session.loginName == account &&
                    (!fromPlugin || extensions.current()) && workspaces.replace(account, workspaceState, next)
            }
        }
    var focus by remember(generation, workspace.id, workspace.revision) { mutableStateOf<OverviewFocus?>(null) }
    fun pluginOverview(from: String? = null) = if (recovery) null
        else PluginOverview(workspaceState, extensions, from, save = { saveWorkspace(it, fromPlugin = true) }) { slot ->
            if (destination == route && moduleStore.current === modules && extensions.current() &&
                window.workspaces.value === workspaceState
            ) {
                focus = OverviewFocus(slot) { focus = null }
                selectTab(MainTab.Overview)
                back()
            }
        }
    val loadingPlugins = needsPlugins && !recovery && catalog == null && !readFailure
    val scheduleDisplay = if (workspace.scheduleView == null || recovery) null else {
        val candidate = remember(extensions, modules, workspace) { extensions.selectedWeek(workspace, modules) }
        remember(candidate, modules, currentWorkspace, loadingPlugins, forceGrid, effectiveTab, route) {
            SchedulePresentation(candidate, modules, loadingPlugins, forceGrid) { builtIn ->
                if (currentWorkspace() && effectiveTab == MainTab.Schedule && route == null) forceGrid = builtIn
            }
        }
    }
    val controls = rememberPluginCardControls(
        window.restorationKey, workspaceState, extensions,
        loading = loadingPlugins,
        overview = !recovery && route == null && effectiveTab == MainTab.Overview,
        page = when {
            route == Destination.PluginPage -> extensions.resolvePage(pageId, pageDigest)
            route == null && effectiveTab == MainTab.Schedule -> scheduleDisplay?.visible?.binding
            else -> null
        },
        save = { saveWorkspace(it, fromPlugin = true) },
    )
    val editing = route == Destination.OverviewSettings || route == Destination.Reminders ||
        savingSource || savingPlugin || controls.editing
    LaunchedEffect(entryRequest, entryDate, backup.busy, sessionOwner, scheduleOwner, modules, editing) {
        val request = entryRequest ?: return@LaunchedEffect
        if (editing || backup.busy || !school.current() || moduleStore.current !== modules) return@LaunchedEffect
        if (request == EntryTarget.Power) {
            open(Destination.Electricity)
        } else if (request == EntryTarget.Homework) {
            back()
            sections.getValue(MainTab.Study).value = null
            selectTab(MainTab.Study)
        } else if (modules.allowsTab(MainTab.Schedule.name)) {
            back()
            val date = scheduleEntryDate(request, entryDate)
            ViewModelProvider(scheduleOwner)[ScheduleViewModel::class.java].showDate(date)
            selectTab(MainTab.Schedule, dated = true)
        } else {
            explainDisabled(Builtin.ScheduleView)
        }
        onEntryHandled()
    }
    CompositionLocalProvider(
        LocalViewModelStoreOwner provides sessionOwner,
        LocalModuleStores provides stores,
        LocalNoticeBinding provides noticeBinding,
        LocalPlugins provides extensions,
        LocalSchedulePresentation provides scheduleDisplay,
        LocalPluginControls provides controls,
    ) {
        AnimatedDetailPage(
            target = route,
            isDetail = { it != null },
            modifier = modifier,
            label = "main destination",
            active = !backup.busy && !savingSource && !savingPlugin && !controls.editing &&
                !(route == Destination.OverviewSettings && guardWorkspace) &&
                !(route == Destination.Reminders && guardReminder),
            retainBase = true,
            previousPage = { null },
            onBack = back,
        ) { page ->
            // Outgoing animations must not retain a stopped reader or a sensitive tab.
            if (page != null && !modules.allows(page)) return@AnimatedDetailPage
            val active = page == route
            val owner = if (page == null) sessionOwner else stores.getValue(modules.owner(page))
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                when (page) {
                    null -> key(dataRevision) {
                        HomeScreen(
                            schoolKey = schoolKey,
                            selectedTab = effectiveTab,
                            workspace = workspace,
                            currentWorkspace = currentWorkspace,
                            focus = focus,
                            tabs = tabs,
                            modules = modules,
                            // Local function references compare equal across different captured
                            // snapshots. Rebind these handlers when the catalog or workspace changes.
                            onSelect = { selectTab(it) },
                            onScheduleDate = { date ->
                                if (modules.allowsTab(MainTab.Schedule.name)) {
                                    ViewModelProvider(scheduleOwner)[ScheduleViewModel::class.java].showDate(date)
                                }
                                selectTab(MainTab.Schedule, dated = true)
                            },
                            onOpen = { if (destination == null && currentWorkspace()) open(it) },
                            onOpenPlugin = { openPluginPage(it) },
                            onManagePlugin = { binding, instance -> managePlugin(binding, instance) },
                            onOpenCell = {
                                if (currentWorkspace()) {
                                    open(Destination.ScheduleRules)
                                    if (destination == Destination.ScheduleRules) cellKey = it
                                }
                            },
                            active = active,
                            sections = sections,
                        )
                    }
                    // A paused window may miss the disabled frame entirely. Never rebind an
                    // existing editor or confirmation to a new activation's write permission.
                    Destination.QuickPayment -> QuickPaymentScreen(active, back)
                    Destination.ScheduleRules -> key(schoolKey, cellKey, schedulePageKey(modules), dataRevision) {
                        ScheduleRulesScreen(cellKey, active, back)
                    }
                    Destination.ScheduleSources -> key(schoolKey, schedulePageKey(modules), dataRevision) {
                        // A shortcut can inspect a local selection without first loading the week or signing in to JWGL.
                        val schedule: ScheduleViewModel = viewModel(moduleOwner(Builtin.ScheduleView))
                        ScheduleSourcesScreen(schedule, active, back, onSaving = { savingSource = it })
                    }
                    Destination.ScheduleCalendar -> key(schoolKey, schedulePageKey(modules), dataRevision) {
                        val schedule: ScheduleViewModel = viewModel(moduleOwner(Builtin.ScheduleView))
                        LaunchedEffect(schedule, active) { if (active) schedule.openSelected() }
                        var sources by rememberSaveable { mutableStateOf(false) }
                        val closeSources = { sources = false }
                        AnimatedDetailPage(
                            target = sources, isDetail = { it }, previousPage = { false }, label = "schedule sources",
                            active = active && !savingSource, retainBase = true, onBack = closeSources,
                        ) { showSources ->
                            if (showSources) {
                                ScheduleSourcesScreen(schedule, active && sources, closeSources, onSaving = { savingSource = it })
                            } else {
                                val state by schedule.uiState.collectAsState()
                                ScheduleCalendarScreen(
                                    state = state,
                                    active = active && !sources,
                                    selectedWeek = state.requestedWeek ?: schedule.visibleWeek,
                                    onSelectTerm = schedule::selectTerm,
                                    onOpenSources = { sources = true },
                                    retry = { schedule.load(true) },
                                    onBack = back,
                                    onSelectWeek = { week ->
                                        if (active && !sources && currentWorkspace() &&
                                            schedule.uiState.value.term == state.term && !schedule.uiState.value.locating
                                        ) {
                                            schedule.requestWeek(week)
                                            back()
                                            selectTab(MainTab.Schedule, dated = true)
                                        }
                                    },
                                )
                            }
                        }
                    }
                    Destination.Plugins, Destination.PluginPage -> when {
                        page == Destination.PluginPage && recovery -> if (active) LaunchedEffect(Unit) { back() }
                        catalog != null && page == Destination.PluginPage -> key(pageId, pageDigest) {
                            PluginPageScreen(
                                pageId, pageDigest, catalog, workspace, modules, active, back,
                                overview = pluginOverview(),
                                onSaving = { savingPlugin = it },
                                applyChange = { applyPluginChange(catalog, it) },
                            )
                        }
                        catalog != null -> PluginScreen(
                            catalog, applyChange = { applyPluginChange(catalog, it) },
                            active = active, onBack = back, onSaving = { savingPlugin = it },
                            onlyDigest = managedDigest, overview = pluginOverview(managedInstance),
                        )
                        readFailure -> LaunchedEffect(Unit) {
                            readFailure = false
                            Toast.makeText(context, "无法读取扩展目录，请检查存储空间", Toast.LENGTH_SHORT).show()
                            back()
                        }
                        else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingHint("正在检查扩展") }
                    }
                    Destination.Reminders -> key(schoolKey) {
                        ReminderScreen(
                            active, remember(account, generation) { ReminderCoordinator(context, account, generation) }, back,
                            requestedExit = entryRequest != null, cancelExit = onEntryHandled, guardExit = { guardReminder = it },
                        )
                    }
                    Destination.Widgets -> WidgetGalleryScreen(onBack = back, active = active)
                    Destination.OverviewSettings -> WorkspaceScreen(
                        owner = window.restorationKey,
                        state = workspaceState, modules = modules, active = active, onBack = back,
                        requestedExit = entryRequest != null, cancelExit = onEntryHandled,
                        recovery = recovery, guardExit = { guardWorkspace = it },
                        onSave = { saveWorkspace(it) },
                    )
                    Destination.Appearance -> AppearanceScreen(onBack = back)
                    Destination.Backup -> key(schoolKey) {
                        BackupScreen(back, backup, restoreOnOpen) { if (school.current()) dataRevision++ }
                    }
                    Destination.Modules -> ModuleScreen(onBack = back, active = active)
                    Destination.Security -> SecurityScreen(onBack = back, active = active)
                    Destination.About -> AboutScreen(onBack = back)
                    Destination.StudyAccount -> StudyAccountScreen(onBack = back, viewModel = studyModel(), active = active)
                    Destination.Account -> {
                        var account by rememberSaveable { mutableStateOf<LinkedAccount?>(null) }
                        val weChat = modules.services.weChat
                        val shown = account?.takeUnless { it == LinkedAccount.WeChat && !weChat }
                        LaunchedEffect(weChat, account) {
                            if (!weChat && account == LinkedAccount.WeChat) account = null
                        }
                        val closeAccount = { account = null }
                        AnimatedDetailPage(
                            target = shown,
                            isDetail = { it != null },
                            label = "linked account",
                            previousPage = { null },
                            active = active,
                            onBack = closeAccount,
                        ) { linked ->
                            val visible = active && linked == shown
                            when (linked) {
                                LinkedAccount.Study -> StudyAccountScreen(onBack = closeAccount, viewModel = studyModel(), active = visible)
                                LinkedAccount.WeChat -> if (weChat) key(schoolKey) {
                                    WeChatAccountScreen(closeAccount, active = visible)
                                }
                                LinkedAccount.Taobao -> TaobaoAccountScreen(closeAccount, active = visible)
                                null -> AccountInfoScreen(
                                    onBack = back,
                                    onStudy = { account = LinkedAccount.Study },
                                    onWeChat = if (weChat) ({
                                        if (school.current()) account = LinkedAccount.WeChat
                                    }) else null,
                                    onTaobao = { account = LinkedAccount.Taobao },
                                    onLogout = onLogout,
                                )
                            }
                        }
                    }
                    else -> {
                        val render = modules.detail(page)
                        if (render != null) render(active, back) else LaunchedEffect(page) { back() }
                    }
                }
            }
        }
    }
}

private val LocalModuleStores = androidx.compose.runtime.compositionLocalOf<Map<Builtin, ViewModelStoreOwner>> { emptyMap() }

@Composable
internal fun moduleOwner(module: Builtin) = LocalModuleStores.current[module] ?: checkNotNull(LocalViewModelStoreOwner.current)

// The activation is an in-process token. Its hash cannot identify a restored Compose group
// in a new process. Save only a page key, never the editor or the permission to write.
@Composable
private fun schedulePageKey(modules: ModuleSnapshot): String =
    rememberSaveable(modules.activation(Builtin.ScheduleView)) { java.util.UUID.randomUUID().toString() }

@Composable
private fun rememberStore(
    factory: ViewModelProvider.Factory,
    revision: Int,
    activation: Any,
): ViewModelStoreOwner {
    val owner = remember(factory, revision, activation) { ModuleOwner(factory) }
    DisposableEffect(owner) { onDispose { owner.clear() } }
    return owner
}

// Main-thread only. Disabled modules and unopened pages need no ViewModelStore.
private class ModuleOwner(
    override val defaultViewModelProviderFactory: ViewModelProvider.Factory,
) : ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
    private var store: ViewModelStore? = null
    override val viewModelStore get() = store ?: ViewModelStore().also { store = it }
    fun clear() { store?.clear() }
}

@Composable
private fun HomeScreen(
    schoolKey: String,
    workspace: Workspace,
    focus: OverviewFocus?,
    currentWorkspace: () -> Boolean,
    selectedTab: MainTab,
    tabs: List<MainTab>,
    modules: ModuleSnapshot,
    onSelect: (MainTab) -> Unit,
    onScheduleDate: (LocalDate) -> Unit,
    onOpen: (Destination) -> Unit,
    onOpenPlugin: (PluginPageBinding) -> Unit,
    onManagePlugin: (CardBinding, String) -> Unit,
    onOpenCell: (String) -> Unit,
    active: Boolean,
    sections: Map<MainTab, MutableState<String?>>,
) {
    val tabStates = rememberSaveableStateHolder()
    val settingsViewModel: SettingsViewModel = viewModel()
    val settings by settingsViewModel.settings.collectAsState()
    val plugins = LocalPlugins.current
    val entries = remember(workspace.tabs, workspace.navigation, modules, plugins, tabs) {
        plugins.barEntries(workspace, modules, tabs)
    }
    val selectedIndex = entries.indexOfFirst { it is BarEntry.Page && it.tab == selectedTab }
    var folder by remember(active, selectedTab, workspace.id, entries, modules) {
        mutableStateOf<BarEntry.Folder?>(null)
    }
    fun launchShortcut(target: BarTarget) {
        if (!active || !currentWorkspace() || !plugins.canLaunchShortcut(target.id, modules)) return
        when (target) {
            is BarTarget.Native -> {
                if (target.destination != Destination.QuickPayment || selectedTab != MainTab.Payment) {
                    onOpen(target.destination)
                }
            }
            is BarTarget.Extension -> if (plugins.canOpen(target.page)) onOpenPlugin(target.page)
        }
    }
    folder?.let { menu ->
        NavigationFolder(menu, modules, dismiss = { folder = null }, launch = { launchShortcut(it) })
    }
    val visibleCards = remember(workspace, modules, plugins) {
        workspace.cards.filter { it.visible && it.available(modules, plugins.cards.keys) }
    }
    val pluginRows = remember(visibleCards, plugins) { plugins.overviewRows(visibleCards) }
    val sources = remember(visibleCards, modules) {
        visibleCards.mapNotNullTo(linkedSetOf(), modules::summarySource).toList()
    }
    // Only the manual refresh includes plugin projections. Toggling one must not restart
    // unrelated built-in subscriptions or retry a failed plan request.
    val refreshSources = remember(sources, pluginRows, plugins, modules, currentWorkspace) {
        { if (currentWorkspace()) plugins.refreshSources(sources, pluginRows.values, modules) else null }
    }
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
                            TabTransition(selectedTab, tabs) { page ->
                                if (page !in tabs) return@TabTransition
                                FloatingTopBarContent(
                                    title = stringResource(page.labelRes),
                                    modifier = Modifier.fillMaxWidth().pageInteraction(active && page == selectedTab),
                                    actions = { TopBarActions(page, modules, onOpen, sources, refreshSources) },
                                )
                            }
                        }
                    }
                } else {
                    BlurredBar(backdrops.takeIf { blurTop }, BarEdge.Top) {
                        TabTransition(selectedTab, tabs) { page ->
                            if (page !in tabs) return@TabTransition
                            SmallTopAppBar(
                                title = stringResource(page.labelRes),
                                modifier = Modifier.fillMaxWidth().pageInteraction(active && page == selectedTab),
                                color = Color.Transparent,
                                actions = { TopBarActions(page, modules, onOpen, sources, refreshSources) },
                            )
                        }
                    }
                }
            },
            bottomBar = {
                // Replacing a slot during a drag must cancel the old gesture, even at the same size.
                key(entries) {
                    BottomBar(
                        entries = entries, modules = modules,
                        settings = settings,
                        selectedIndex = selectedIndex,
                        onSelected = select@{ index ->
                            if (!active || folder != null || !currentWorkspace()) return@select
                            when (val item = entries.getOrNull(index)) {
                                is BarEntry.Page -> onSelect(item.tab)
                                is BarEntry.Action -> launchShortcut(item.target)
                                is BarEntry.Folder -> folder = item
                                null -> Unit
                            }
                        },
                        ink = backdrops.takeIf { blurBottom },
                        glass = backdrops?.glass,
                        blurBottom = blurBottom,
                        useGlass = useGlass,
                        floatingInsets = bottomInsets,
                    )
                }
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
                        tabs = tabs,
                        retainTab = { it != MainTab.Payment },
                        previousPage = { MainTab.Overview },
                        onBack = { onSelect(MainTab.Overview) },
                    ) { page ->
                        if (page !in tabs) return@AnimatedDetailPage
                        val pageActive = active && page == selectedTab
                        Box(Modifier.fillMaxSize().pageInteraction(pageActive), contentAlignment = Alignment.TopCenter) {
                            // 课表的壁纸采样层需要完整视口，网格宽度由课表页限制。
                            val width = if (page == MainTab.Schedule) Modifier else Modifier.widthIn(max = 720.dp)
                            Box(width.fillMaxSize()) {
                                CompositionLocalProvider(LocalViewModelStoreOwner provides moduleOwner(modules.tabOwner(page.name))) {
                                    tabStates.SaveableStateProvider(page.name) {
                                        when (page) {
                                            MainTab.Overview -> key(workspace.id) { OverviewScreen(
                                                active = pageActive,
                                                contentPadding = padding,
                                                scrollUnderTopBar = scrollUnderTopBar,
                                                cards = visibleCards,
                                                focus = focus,
                                                pluginRows = pluginRows,
                                                actions = workspace.actions,
                                                sources = sources,
                                                modules = modules,
                                                onOpen = onOpen,
                                                onOpenPlugin = onOpenPlugin,
                                                onManagePlugin = onManagePlugin,
                                                onOpenSchedule = open@{ date ->
                                                    if (!pageActive || !currentWorkspace()) return@open
                                                    onScheduleDate(date)
                                                },
                                                onOpenTab = open@{ name ->
                                                    if (!pageActive || !currentWorkspace()) return@open
                                                    val target = MainTab.valueOf(modules.resolveTab(name) ?: return@open)
                                                    sections.getValue(target).value = null
                                                    onSelect(target)
                                                },
                                            ) }
                                            MainTab.Payment -> DadaCodeScreen(
                                                custom = settings.dada,
                                                contentPadding = padding,
                                                scrollUnderBottomBar = floatingBottom,
                                                active = pageActive && folder == null,
                                            )
                                            MainTab.More -> MoreScreen(
                                                contentPadding = padding,
                                                scrollUnderTopBar = scrollUnderTopBar,
                                                onOpen = onOpen,
                                                onOpenPlugin = onOpenPlugin,
                                                workspaceName = workspace.name,
                                            )
                                            MainTab.Schedule, MainTab.Study -> key(if (page == MainTab.Schedule) schoolKey else null) {
                                                modules.tabContent(page.name)?.body?.invoke(
                                                    TabInput(pageActive, padding, sections.getValue(page), onOpen, onOpenCell),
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
    }
}

@Composable
private fun TabTransition(selectedTab: MainTab, tabs: List<MainTab>, content: @Composable (MainTab) -> Unit) {
    AnimatedContent(
        targetState = selectedTab,
        transitionSpec = { slideBetweenTabs(tabs.indexOf(targetState) > tabs.indexOf(initialState)) },
        label = "bottom tab",
    ) { page -> content(page) }
}

/** 各主标签顶栏右侧的操作。 */
@Composable
private fun RowScope.TopBarActions(
    page: MainTab,
    modules: ModuleSnapshot,
    onOpen: (Destination) -> Unit,
    nativeSources: List<OverviewItem>,
    refreshSources: () -> List<OverviewItem>?,
) {
    when (page) {
        MainTab.Overview -> {
            val cards = remember(refreshSources) { refreshSources().orEmpty() }
            val overview: OverviewViewModel = viewModel(moduleOwner(Builtin.Host))
            val state by overview.uiState.collectAsState()
            val summaries = cards.mapNotNull { item ->
                val manual = modules.summary(item)?.manual ?: return@mapNotNull null
                item to key(item) { manual(item in nativeSources) }
            }
            val refreshing = state.loading ||
                summaries.any { (_, handle) -> handle.loading }
            RefreshAction(refreshing) {
                // A second window can hide the last consumer, revoke a grant or change accounts.
                val current = refreshSources() ?: return@RefreshAction
                overview.refresh()
                for ((item, handle) in summaries) {
                    if (item in current) handle.request { refreshSources()?.contains(item) == true }
                }
            }
        }
        MainTab.Payment -> TopBarAction("自定义") { onOpen(Destination.DadaStyle) }
        else -> modules.tabContent(page.name)?.actions?.invoke(onOpen) ?: Unit
    }
}

/** 底栏：普通 NavigationBar（可毛玻璃）或 KernelSU 同款悬浮液态玻璃栏。 */
@Composable
private fun BottomBar(
    entries: List<BarEntry>,
    modules: ModuleSnapshot,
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
                    tabsCount = entries.size,
                    isPage = { entries[it] is BarEntry.Page },
                    isBlurEnabled = useGlass,
                ) { activateTab ->
                    entries.forEachIndexed { index, item ->
                        FloatingBottomBarItem(
                            selected = selectedIndex == index,
                            isPage = item is BarEntry.Page,
                            onClick = { activateTab(index) },
                        ) {
                            Icon(
                                imageVector = item.icon(modules),
                                contentDescription = item.title(),
                            )
                            Text(
                                text = item.title(),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        blurBottom -> BlurredBar(ink, BarEdge.Bottom) {
            NavigationBar(color = Color.Transparent, showDivider = false) {
                NavigationItems(entries, modules, selectedIndex, onSelected)
            }
        }
        else -> NavigationBar { NavigationItems(entries, modules, selectedIndex, onSelected) }
    }
}

@Composable
private fun RowScope.NavigationItems(
    entries: List<BarEntry>, modules: ModuleSnapshot, selectedIndex: Int, onSelected: (Int) -> Unit,
) {
    entries.forEachIndexed { index, item ->
        NavigationBarItem(
            selected = selectedIndex == index,
            onClick = { onSelected(index) },
            icon = item.icon(modules),
            label = item.title(),
        )
    }
}
