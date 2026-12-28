package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.workspace.WorkspaceCard
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import androidx.compose.foundation.lazy.LazyRow
import com.sh1roko.sdjupocket.data.local.OverviewOption
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.FeatureCardHeader
import com.sh1roko.sdjupocket.ui.component.LoadingHint
import com.sh1roko.sdjupocket.ui.component.MetricText
import com.sh1roko.sdjupocket.ui.component.rememberCampusClock
import com.sh1roko.sdjupocket.ui.screen.station.StationCount
import com.sh1roko.sdjupocket.ui.screen.study.AssignmentCountdown
import com.sh1roko.sdjupocket.ui.screen.study.deadlineLabel
import com.sh1roko.sdjupocket.ui.theme.ElectricityIcon
import com.sh1roko.sdjupocket.ui.theme.TabOverviewIcon
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import com.sh1roko.sdjupocket.ui.viewmodel.AcademicViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.OverviewUiState
import com.sh1roko.sdjupocket.ui.viewmodel.OverviewViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.StudyUiState
import com.sh1roko.sdjupocket.ui.viewmodel.StudyViewModel
import java.time.Instant
import java.util.Locale
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.BankCards
import top.yukonga.miuix.kmp.icon.extended.Tasks
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Render only configured cards. Keep page loads independent of lazy item composition.
 */
internal class OverviewFocus(val instance: String, val consumed: () -> Unit)

@Composable
internal fun OverviewScreen(
    cards: List<WorkspaceCard>,
    pluginRows: Map<String, CardBinding>,
    actions: List<String>,
    sources: List<OverviewItem>,
    modules: ModuleSnapshot,
    onOpen: (Destination) -> Unit,
    onOpenPlugin: (PluginPageBinding) -> Unit,
    onManagePlugin: (CardBinding, String) -> Unit,
    modifier: Modifier = Modifier,
    focus: OverviewFocus? = null,
    active: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(),
    onOpenSchedule: (Boolean) -> Unit = {},
    onOpenHomework: () -> Unit = {},
    onOpenElectricity: () -> Unit = {},
    onOpenCard: () -> Unit = {},
    scrollUnderTopBar: Boolean = false,
    viewModel: OverviewViewModel = viewModel(LocalOverviewStore.current),
    studyViewModel: StudyViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val visible = sources
    val surface = LocalPlugins.current
    val shortcuts = remember(modules, actions, surface) {
        actions.filter { id -> modules.resolveAction(id) != null || id in surface.pages }
    }
    val scroll = rememberLazyListState()
    val officialExams = OverviewItem.Exams in visible
    val academic = if (officialExams || OverviewItem.Plan in visible) {
        viewModel<AcademicViewModel>(moduleOwner(Builtin.Academic))
    } else null
    val data = rememberPluginProjections(
        active, pluginRows, modules, scroll, automaticExams = !officialExams,
        automaticAssignments = OverviewItem.Homework !in visible,
    )
    val clock = rememberCampusClock(active && (officialExams || data.examVisible || visible.any {
        it == OverviewItem.Homework || it == OverviewItem.Schedule || it == OverviewItem.Clock
    }))
    if (active) LifecycleResumeEffect(viewModel, visible) {
        viewModel.onScreenShown(visible)
        onPauseOrDispose { viewModel.onScreenHidden() }
    }
    if (active && OverviewItem.Homework in visible) LaunchedEffect(studyViewModel) {
        studyViewModel.linkChanges.collect { studyViewModel.loadIfNeeded() }
    }
    if (active && academic != null) {
        if (officialExams) LaunchedEffect(academic.exams) { academic.exams.observe() }
        if (OverviewItem.Plan in visible) LaunchedEffect(academic.plan) { academic.plan.observe() }
    }
    if (active && (OverviewItem.Schedule in visible || OverviewItem.Clock in visible)) {
        LaunchedEffect(clock, viewModel) { snapshotFlow { clock.value }.collect { viewModel.onClockTick() } }
    }
    // A single visible instance owns the WebView. All copies observe the same count.
    val stationLeader by remember(cards, scroll) {
        val candidates = cards.filter { it.item == OverviewItem.Station && it.options[OverviewOption.ParcelCount] }
            .map { it.instance }.toSet()
        derivedStateOf { scroll.layoutInfo.visibleItemsInfo.firstOrNull { it.key in candidates }?.key }
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 612.dp && LocalDensity.current.fontScale <= 1.25f
        val rows = remember(cards, wide) { overviewRows(cards, wide) { it.item } }
        // Jump once to the actual row after filtering and wide-screen pairing. Ordinary tab
        // switches continue to restore their own scroll positions.
        if (active && focus != null) LaunchedEffect(focus, rows, shortcuts) {
            val row = rows.indexOfFirst { group -> group.any { it.instance == focus.instance } }
            if (row >= 0) scroll.scrollToItem(row + 1 + if (shortcuts.isEmpty()) 0 else 1)
            focus.consumed()
        }
        val top = contentPadding.calculateTopPadding()
        LazyColumn(
            state = scroll,
            modifier = Modifier.fillMaxSize().padding(top = if (scrollUnderTopBar) 0.dp else top),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp, top = if (scrollUnderTopBar) top + 12.dp else 12.dp,
                bottom = contentPadding.calculateBottomPadding() + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item("greeting") {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (state.userName.isEmpty()) "同学你好" else "你好，" + state.userName,
                        style = MiuixTheme.textStyles.title2,
                        color = MiuixTheme.colorScheme.onBackground,
                    )
                    if (state.loginName.isNotBlank()) OverviewDetail(state.loginName)
                    state.error?.let { Text(it, color = MiuixTheme.colorScheme.error) }
                }
            }
            if (shortcuts.isNotEmpty()) item("shortcuts") {
                AppCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(horizontal = 6.dp)) {
                    LazyRow {
                        items(shortcuts, key = { it }) { id ->
                            val page = surface.pages[id]
                            val title = if (page == null) workspaceLabel(id) else "插件 · ${surface.pageLabel(page, compact = true)}"
                            TopBarAction(title, enabled = active) {
                                if (page == null) modules.resolveAction(id)?.let(onOpen) else onOpenPlugin(page)
                            }
                        }
                    }
                }
            }
            if (cards.isEmpty()) item {
                val paused = modules.cards.isEmpty()
                OverviewCard(if (paused) "模块管理" else "自定义工作区", TabOverviewIcon, {
                    onOpen(if (paused) Destination.Modules else Destination.OverviewSettings)
                }) {
                    OverviewDetail(if (paused) "卡片所属模块均已停用，点此重新启用" else "所有卡片均已隐藏，点此选择要显示的卡片")
                }
            }
            items(rows, key = { it.first().instance }) { row ->
                val instance = row.first()
                val card = instance.item
                if (card == null) {
                    if (!instance.supported) return@items
                    val binding = pluginRows[instance.instance] ?: return@items
                    ExtensionSummary(
                        binding, modules, clock, data, onOpen,
                        rowKey = instance.instance, openPage = onOpenPlugin, manage = { onManagePlugin(binding, instance.instance) },
                    )
                    return@items
                }
                val options = instance.options
                val inView by remember(instance.instance) {
                    derivedStateOf { scroll.layoutInfo.visibleItemsInfo.any { it.key == instance.instance } }
                }
                when {
                    row.size == 2 -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach {
                            if (it.item == OverviewItem.Electricity) ElectricitySummary(Modifier.weight(1f), state, it.options, onOpenElectricity)
                            else CampusCardSummary(Modifier.weight(1f), state, it.options, onOpenCard)
                        }
                    }
                    card == OverviewItem.Schedule -> TodayScheduleCard(state, clock, options, { onOpenSchedule(instance.offset == 1) }, instance.offset == 1)
                    card == OverviewItem.Homework -> HomeworkSummary(studyViewModel.state.collectAsState().value, clock, options, onOpenHomework)
                    card == OverviewItem.Exams -> ExamSummary(requireNotNull(academic).exams.state.collectAsState().value, clock, options) {
                        onOpen(Destination.ExamsAndGrades)
                    }
                    card == OverviewItem.Plan -> PlanSummaryCard(requireNotNull(academic).plan.state.collectAsState().value, options) {
                        onOpen(Destination.TrainingPlan)
                    }
                    card == OverviewItem.Electricity -> ElectricitySummary(Modifier, state, options, onOpenElectricity)
                    card == OverviewItem.Card -> CampusCardSummary(Modifier, state, options, onOpenCard)
                    card == OverviewItem.Station -> Box(Modifier.fillMaxWidth()) {
                        val open = { onOpen(Destination.Station) }
                        if (options[OverviewOption.ParcelCount]) {
                            StationCount(active && stationLeader == instance.instance, model = androidx.lifecycle.viewmodel.compose.viewModel(moduleOwner(Builtin.Station))) { count, hint ->
                                StationSummary(options, count, hint, open)
                            }
                        } else StationSummary(options, null, "查看身份码与包裹详情", open)
                    }
                    else -> modules.summary(card)?.invoke(active && inView, state, options)
                        ?: OverviewDetail("暂时无法展示该卡片")
                }
            }
        }
    }
}

// Preserve the tablet pair only if the user kept these two summaries adjacent.
internal fun overviewRows(visible: List<OverviewItem>, wide: Boolean) = overviewRows(visible, wide) { it }

private fun <T> overviewRows(visible: List<T>, wide: Boolean, kind: (T) -> OverviewItem?): List<List<T>> {
    val compact = setOf(OverviewItem.Electricity, OverviewItem.Card)
    return buildList {
        var i = 0
        while (i < visible.size) {
            val first = visible[i++]
            val next = visible.getOrNull(i)?.let(kind)
            if (wide && kind(first) in compact && next in compact && kind(first) != next) add(listOf(first, visible[i++]))
            else add(listOf(first))
        }
    }
}

@Composable
internal fun StationSummary(options: OverviewOptions, count: String?, hint: String, onOpen: (() -> Unit)?) {
    OverviewCard(OverviewItem.Station.title, OverviewItem.Station.icon, onOpen) {
        if (options[OverviewOption.ParcelCount]) {
            if (count == null) LoadingHint("正在查询待取包裹")
            else MetricText(count, style = MiuixTheme.textStyles.title3)
        }
        if (options[OverviewOption.StationHint]) OverviewDetail(hint)
    }
}

@Composable
internal fun HomeworkSummary(state: StudyUiState, clock: State<Instant>, options: OverviewOptions, onOpen: (() -> Unit)?) {
    val now by clock
    val pending = state.pendingAssignments(now)
    OverviewCard("作业", MiuixIcons.Tasks, onOpen) {
        when {
            !state.connected -> OverviewDetail(state.accountMessage ?: "登录学习通后查看待交作业")
            !pending.isNullOrEmpty() -> {
                val shown = if (options[OverviewOption.MoreHomework]) pending.sortedBy { it.deadline }.take(3)
                    else listOf(pending.minBy { it.deadline })
                shown.forEachIndexed { i, next ->
                    if (i > 0) Spacer(Modifier.height(4.dp))
                    MetricText(next.title, style = MiuixTheme.textStyles.title3)
                    if (options[OverviewOption.Course] && next.course.isNotBlank()) OverviewDetail(next.course)
                    AssignmentCountdown(next, now)
                    if (options[OverviewOption.Deadline]) OverviewDetail(next.deadlineLabel())
                }
                val urgent = if (options[OverviewOption.UrgentCount]) " · 24 小时内到期 ${pending.count { it.isUrgent(now) }} 项" else ""
                OverviewDetail("${pending.size} 项待交$urgent")
                state.assignmentError?.let { OverviewDetail(it) }
            }
            state.assignmentError != null -> OverviewDetail(state.assignmentError)
            pending != null -> OverviewDetail("暂无待交作业")
            else -> LoadingHint("正在读取作业")
        }
    }
}

@Composable
internal fun TodayScheduleCard(
    state: OverviewUiState, clock: State<Instant>, options: OverviewOptions, onOpen: (() -> Unit)?,
    tomorrow: Boolean = false,
) {
    val entries = if (tomorrow) state.tomorrowCourses else state.todayCourses
    OverviewCard(if (tomorrow) "明日课表" else "今日课表", TabScheduleIcon, onOpen) {
        val rulesUnavailable = if (tomorrow) state.tomorrowRulesUnavailable else state.scheduleRulesUnavailable
        if (rulesUnavailable) {
            OverviewDetail("课程规则读取失败，请刷新重试")
            return@OverviewCard
        }
        val adjacent = tomorrow && state.adjacentTerm
        if (adjacent && state.adjacentUpdatedAt == null) {
            OverviewDetail("暂无新学期课表")
        } else if ((tomorrow && state.tomorrowRulesLoading) || (!adjacent && state.todayTitle.isBlank())) {
            LoadingHint("正在读取课表")
        } else if (tomorrow && (adjacent || state.scheduleError == null)) {
            val title = entries.firstOrNull()?.let { "首节 ${it.startTime} · ${it.name}" } ?: "明天没课"
            MetricText(title, style = MiuixTheme.textStyles.title3)
        }
        else if (!tomorrow && state.todayTitle != "今日课表") MetricText(state.todayTitle, style = MiuixTheme.textStyles.title3)
        if (tomorrow && entries.isNotEmpty()) OverviewDetail("共 ${entries.size} 节课")
        if (!tomorrow && state.todayDetail.isNotBlank()) OverviewDetail(state.todayDetail)
        val cachedAt = if (adjacent) state.adjacentUpdatedAt
            else state.scheduleUpdatedAt.takeIf { state.scheduleFromCache }
        val origin = if (tomorrow) state.tomorrowOrigin else state.todayOrigin
        if (origin != null && origin != ScheduleOrigin.SCHOOL) {
            OverviewDetail(origin.title)
        } else if (cachedAt != null && cachedAt > 0L) {
            OverviewDetail("离线数据 · 更新于 ${ScheduleViewModel.formatUpdatedAt(cachedAt)}")
        }
        if (!adjacent) state.scheduleError?.let {
            Text(it, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.error)
        }
        if (options[OverviewOption.Courses] && entries.isNotEmpty()) {
            val courses = if (!tomorrow && options[OverviewOption.Remaining]) {
                val now = clock.value.atZone(com.sh1roko.sdjupocket.data.model.campusTimeZone).toLocalTime()
                entries.filter { course ->
                    runCatching { java.time.LocalTime.parse(course.endTime.take(5)) > now }.getOrDefault(true)
                }
            } else entries
            if (courses.isNotEmpty()) {
                Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    courses.forEach { CourseTimelineRow(it, options) }
                }
            }
        }
    }
}

@Composable
private fun CourseTimelineRow(course: ScheduleEntry, options: OverviewOptions) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.background(colors.primary.copy(alpha = 0.10f), RoundedCornerShape(8.dp))) {
            Text(
                if (options[OverviewOption.EndTime] && course.endTime.isNotBlank()) {
                    course.startTime + "\n" + course.endTime
                } else course.startTime,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                style = MiuixTheme.textStyles.footnote1,
                color = colors.primary,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(course.name, style = MiuixTheme.textStyles.footnote1)
            val details = listOfNotNull(
                course.place.trim().let { if (options[OverviewOption.FullPlace]) it else it.substringAfterLast(' ') }
                    .takeIf { it.isNotBlank() },
                course.teacher.takeIf { options[OverviewOption.Teacher] && it.isNotBlank() },
            )
            if (details.isNotEmpty()) OverviewDetail(details.joinToString(" · "))
            if (options[OverviewOption.LessonNote] && course.note.isNotBlank()) OverviewDetail(course.note)
        }
    }
}

@Composable
internal fun ElectricitySummary(modifier: Modifier, state: OverviewUiState, options: OverviewOptions, onOpen: (() -> Unit)?) {
    OverviewCard("宿舍电量", ElectricityIcon, onOpen, modifier) {
        when {
            state.roomNo.isBlank() -> {
                Text("填写房间号", style = MiuixTheme.textStyles.title3, color = MiuixTheme.colorScheme.primary)
                OverviewDetail("配置后查看剩余电量与可用天数")
            }
            state.electricityAvailable -> {
                fun energy(kwh: Double) = if (options[OverviewOption.PrecisePower]) format2(kwh) else format1(kwh)
                MetricText("${energy(state.remainingKwh)} 度")
                if (options[OverviewOption.Yesterday]) {
                    OverviewDetail(state.yesterdayUsage?.let { "昨日用电 ${energy(it)} 度" } ?: "暂无昨日用电记录")
                }
                if (options[OverviewOption.PowerDate] && state.powerDate.isNotBlank()) OverviewDetail("抄表日期 ${state.powerDate}")
                if (options[OverviewOption.Estimate]) OverviewDetail(state.estimatedDays?.let { "按历史用量预计还能用 ${format1(it)} 天" } ?: "数据不足，无法估算可用天数")
            }
            else -> {
                if (state.loading) LoadingHint("正在读取用电数据") else Text("暂无用电数据", style = MiuixTheme.textStyles.title3)
                if (!state.loading) OverviewDetail(state.electricityError ?: "点开详情或刷新重试")
            }
        }
        if (options[OverviewOption.Room] && state.roomNo.isNotBlank()) OverviewDetail("房间号 ${state.roomNo}")
    }
}

@Composable
internal fun CampusCardSummary(modifier: Modifier, state: OverviewUiState, options: OverviewOptions, onOpen: (() -> Unit)?) {
    OverviewCard("校园卡", MiuixIcons.BankCards, onOpen, modifier) {
        if (state.cardAvailable) {
            if (options[OverviewOption.Balance]) {
                MetricText(state.cardBalance?.let { "¥${format2(it)}" } ?: "暂无余额数据")
            }
            if (options[OverviewOption.Balance] && options[OverviewOption.BalanceDate] && state.balanceDate.isNotBlank()) {
                OverviewDetail("余额更新于 ${state.balanceDate}")
            }
            val periods = buildList {
                if (options[OverviewOption.Spending]) add("今日" to state.todaySpend)
                if (options[OverviewOption.WeekSpend]) add("本周" to state.weekSpend)
                if (options[OverviewOption.MonthSpend]) add("本月" to state.monthSpend)
            }
            if (periods.isNotEmpty()) {
                periods.forEach { (label, amount) -> OverviewDetail("${label}消费 ¥${format2(amount)}") }
                if (state.cardError == null) OverviewDetail("基于本地流水，可能不完整")
            } else if (!options[OverviewOption.Balance]) {
                OverviewDetail("金额已隐藏 · 点按查看详情")
            }
            state.cardError?.let { OverviewDetail(it) }
        } else {
            if (state.loading && state.cardError == null) LoadingHint("正在读取校园卡")
            else OverviewDetail(state.cardError ?: "暂无校园卡数据")
        }
    }
}

@Composable
internal fun OverviewCard(
    title: String,
    icon: ImageVector,
    onOpen: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Settings uses the same content without a navigation target or an extra card surface.
    if (onOpen == null) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.primary)
            content()
        }
        return
    }
    AppCard(
        modifier = modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen),
        insideMargin = PaddingValues(16.dp),
    ) {
        Column(Modifier.fillMaxWidth().animateContentSize(tween(220)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FeatureCardHeader(title, icon, navigates = true)
            Spacer(Modifier.height(2.dp))
            content()
        }
    }
}

@Composable
internal fun OverviewDetail(text: String) {
    Text(text, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}

private fun format1(value: Double): String = String.format(Locale.ROOT, "%.1f", value)

private fun format2(value: Double): String = String.format(Locale.ROOT, "%.2f", value)
