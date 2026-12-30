package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewOption
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.features.study.assignmentSummary
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.modules.SummaryInput
import com.sh1roko.sdjupocket.modules.rememberCourseSummaries
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.FeatureCardHeader
import com.sh1roko.sdjupocket.ui.component.LoadingHint
import com.sh1roko.sdjupocket.ui.component.MetricText
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.rememberCampusClock
import com.sh1roko.sdjupocket.ui.screen.study.AssignmentCountdown
import com.sh1roko.sdjupocket.ui.screen.study.deadlineLabel
import com.sh1roko.sdjupocket.ui.theme.ElectricityIcon
import com.sh1roko.sdjupocket.ui.theme.TabOverviewIcon
import com.sh1roko.sdjupocket.ui.viewmodel.CardSummaryState
import com.sh1roko.sdjupocket.ui.viewmodel.ElectricitySummaryState
import com.sh1roko.sdjupocket.ui.viewmodel.OverviewViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.StudyUiState
import com.sh1roko.sdjupocket.workspace.WorkspaceCard
import java.time.Instant
import java.time.LocalDate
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
    onOpenSchedule: (LocalDate) -> Unit = {},
    onOpenTab: (String) -> Unit,
    scrollUnderTopBar: Boolean = false,
    viewModel: OverviewViewModel = viewModel(moduleOwner(Builtin.Host)),
) {
    val state by viewModel.uiState.collectAsState()
    val visible = sources
    val surface = LocalPlugins.current
    val shortcuts = remember(modules, actions, surface) {
        actions.filter { id -> modules.resolveAction(id) != null || id in surface.pages }
    }
    val scroll = rememberLazyListState()
    val summaries = remember(cards, modules) {
        cards.mapNotNull { it.item?.let(modules::summary) }.distinct()
    }
    val renderers = summaries.associateWith { summary -> key(summary) { summary.bind(active) } }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val scale = LocalDensity.current.fontScale
        val rows = remember(cards, maxWidth, scale) { overviewGrid(cards, maxWidth, scale) }
        val compact = overviewHalfWidth(maxWidth) < 266.dp * scale.coerceAtLeast(1f)
        val viewport = remember(rows, maxWidth, scale) { OverviewViewport(rows) }
        val data = rememberPluginProjections(active, pluginRows, modules, scroll, visible, viewport)
        val clock = rememberCampusClock(active && (data.examVisible || visible.any {
            modules.summary(it)?.usesClock == true
        }))
        val courses = rememberCourseSummaries(active, modules, cards, clock, onOpenSchedule)
        // Jump once to the actual row after filtering and grid placement. Ordinary tab
        // switches continue to restore their own scroll positions.
        if (active && focus != null) LaunchedEffect(focus, rows, shortcuts) {
            val row = rows.indexOfFirst { group -> group.cards.any { it.instance == focus.instance } }
            if (row >= 0) scroll.scrollToItem(row + 1 + if (shortcuts.isEmpty()) 0 else 1)
            focus.consumed()
        }
        val top = contentPadding.calculateTopPadding()
        LazyColumn(
            state = scroll,
            modifier = Modifier.fillMaxSize().padding(top = if (scrollUnderTopBar) 0.dp else top),
            contentPadding = PaddingValues(
                start = overviewMargin, end = overviewMargin, top = if (scrollUnderTopBar) top + 12.dp else 12.dp,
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
                OverviewCard(if (paused) "内置组件" else "自定义工作区", TabOverviewIcon, {
                    onOpen(if (paused) Destination.Modules else Destination.OverviewSettings)
                }) {
                    OverviewDetail(if (paused) "卡片所属模块均已停用，点此重新启用" else "所有卡片均已隐藏，点此选择要显示的卡片")
                }
            }
            items(rows, key = { it.key }) { row ->
                @Composable
                fun renderCard(entry: WorkspaceCard) {
                    if (entry.item == null) {
                        val binding = pluginRows[entry.instance] ?: return
                        if (!entry.supported) return
                        ExtensionSummary(
                            binding, modules, clock, data, onOpen,
                            rowKey = entry.instance, openPage = onOpenPlugin, manage = { onManagePlugin(binding, entry.instance) },
                        )
                        return
                    }
                    val inView by remember(scroll, viewport, row.key, entry.instance) {
                        derivedStateOf {
                            val layout = scroll.layoutInfo
                            layout.visibleItemsInfo.any { item ->
                                item.key == row.key && viewport.visible(
                                    row, entry, item.offset, layout.viewportStartOffset, layout.viewportEndOffset,
                                )
                            }
                        }
                    }
                    val summary = entry.item?.let(modules::summary)
                    val render = renderers[summary]
                    if (summary == null || render == null) {
                        OverviewDetail("暂时无法展示该卡片")
                        return
                    }
                    val open: (() -> Unit)? = summary.destination?.takeIf(modules::allows)?.let { target -> { onOpen(target) } }
                        ?: summary.tab?.let(modules::resolveTab)?.let { name -> { onOpenTab(name) } }
                    val presentation = surface.selectedPresentation(entry, modules)?.display?.root
                    render(SummaryInput(active && inView, courses, entry.offset, clock, entry.options, open, presentation))
                }
                if (row.split) {
                    CompositionLocalProvider(LocalCompactOverview provides compact) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Absolute.spacedBy(overviewGap)) {
                            if (row.rightOnly) Spacer(Modifier.weight(1f))
                            row.cards.forEach { entry ->
                                key(entry.instance) {
                                    Box(Modifier.weight(1f).onSizeChanged { viewport.measured(entry, it.height) }) {
                                        renderCard(entry)
                                    }
                                }
                            }
                            if (!row.rightOnly && row.second == null) Spacer(Modifier.weight(1f))
                        }
                    }
                } else renderCard(row.first)
            }
        }
    }
}

// Shared by the host and extension renderers. Full-width screens retain their normal styling.
internal val LocalCompactOverview = staticCompositionLocalOf { false }

@Composable
internal fun StationSummary(options: OverviewOptions, count: String?, hint: String, onOpen: (() -> Unit)?) {
    OverviewCard(OverviewItem.Station.title, OverviewItem.Station.icon, onOpen) {
        if (options[OverviewOption.ParcelCount]) {
            if (count == null) LoadingHint("正在查询待取包裹")
            else MetricText(count, style = MiuixTheme.textStyles.title3)
        }
        if (options[OverviewOption.StationHint] || (onOpen == null && !options[OverviewOption.ParcelCount])) OverviewDetail(hint)
    }
}

@Composable
internal fun HomeworkSummary(state: StudyUiState, clock: State<Instant>, options: OverviewOptions, onOpen: (() -> Unit)?) {
    val now by clock
    val summary = state.assignments?.let { assignmentSummary(it, now, if (options[OverviewOption.MoreHomework]) 3 else 1) }
    OverviewCard("作业", MiuixIcons.Tasks, onOpen) {
        when {
            !state.connected -> OverviewDetail(state.accountMessage ?: "登录学习通后查看待交作业")
            summary != null && summary.pendingCount > 0 -> {
                summary.nearest.forEachIndexed { i, next ->
                    if (i > 0) Spacer(Modifier.height(4.dp))
                    MetricText(next.title, style = MiuixTheme.textStyles.title3)
                    if (options[OverviewOption.Course] && next.course.isNotBlank()) OverviewDetail(next.course)
                    AssignmentCountdown(next, now)
                    if (options[OverviewOption.Deadline]) OverviewDetail(next.deadlineLabel())
                }
                val urgent = if (options[OverviewOption.UrgentCount]) " · 24 小时内到期 ${summary.urgentCount} 项" else ""
                OverviewDetail("${summary.pendingCount} 项待交$urgent")
                state.assignmentError?.let { OverviewDetail(it) }
            }
            state.assignmentError != null -> OverviewDetail(state.assignmentError)
            summary != null -> OverviewDetail("暂无待交作业")
            else -> LoadingHint("正在读取作业")
        }
    }
}

@Composable
internal fun ElectricitySummary(modifier: Modifier, state: ElectricitySummaryState, options: OverviewOptions, onOpen: (() -> Unit)?) {
    OverviewCard("宿舍电量", ElectricityIcon, onOpen, modifier) {
        when {
            state.roomNo.isBlank() -> {
                Text(if (onOpen == null) "尚未设置房间号" else "填写房间号", style = MiuixTheme.textStyles.title3, color = MiuixTheme.colorScheme.primary)
                OverviewDetail(if (onOpen == null && !LocalOverviewPreview.current) "在内置组件中启用宿舍用电页后配置" else "配置后查看剩余电量与可用天数")
            }
            state.electricityAvailable -> {
                fun energy(kwh: Double) = if (options[OverviewOption.PrecisePower]) format2(kwh) else format1(kwh)
                OverviewMetric("${energy(state.remainingKwh)} 度")
                if (options[OverviewOption.Yesterday]) {
                    OverviewDetail(state.yesterdayUsage?.let { "昨日用电 ${energy(it)} 度" } ?: "暂无昨日用电记录")
                }
                if (options[OverviewOption.PowerDate] && state.powerDate.isNotBlank()) OverviewDetail("抄表日期 ${state.powerDate}")
                if (options[OverviewOption.Estimate]) OverviewDetail(state.estimatedDays?.let { "按历史用量预计还能用 ${format1(it)} 天" } ?: "数据不足，无法估算可用天数")
                state.electricityError?.let { OverviewDetail(it) }
            }
            else -> {
                if (state.loading) LoadingHint("正在读取用电数据") else Text("暂无用电数据", style = MiuixTheme.textStyles.title3)
                if (!state.loading) OverviewDetail(state.electricityError ?: if (onOpen != null) "点开详情或刷新重试" else "请刷新重试")
            }
        }
        if (options[OverviewOption.Room] && state.roomNo.isNotBlank()) OverviewDetail("房间号 ${state.roomNo}")
    }
}

@Composable
internal fun CampusCardSummary(modifier: Modifier, state: CardSummaryState, options: OverviewOptions, onOpen: (() -> Unit)?) {
    OverviewCard("校园卡", MiuixIcons.BankCards, onOpen, modifier) {
        if (state.cardAvailable) {
            if (options[OverviewOption.Balance]) {
                OverviewMetric(state.cardBalance?.let { "¥${format2(it)}" } ?: "暂无余额数据")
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
                OverviewDetail(if (onOpen == null) "金额已隐藏" else "金额已隐藏 · 点按查看详情")
            }
            state.cardError?.let { OverviewDetail(it) }
        } else {
            if (state.loading && state.cardError == null) LoadingHint("正在读取校园卡")
            else OverviewDetail(state.cardError ?: "暂无校园卡数据")
        }
    }
}

internal val LocalOverviewPreview = staticCompositionLocalOf { false }

@Composable
internal fun OverviewCard(
    title: String,
    icon: ImageVector,
    onOpen: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Settings uses the same content without a navigation target or an extra card surface.
    if (LocalOverviewPreview.current) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.primary)
            content()
        }
        return
    }
    AppCard(
        modifier = modifier.fillMaxWidth().then(if (onOpen == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onOpen)),
        insideMargin = PaddingValues(if (LocalCompactOverview.current) 12.dp else 16.dp),
    ) {
        Column(Modifier.fillMaxWidth().animateContentSize(tween(220)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FeatureCardHeader(title, icon, navigates = onOpen != null, compact = LocalCompactOverview.current)
            Spacer(Modifier.height(2.dp))
            content()
        }
    }
}

@Composable
private fun OverviewMetric(text: String) {
    val styles = MiuixTheme.textStyles
    MetricText(text, style = if (LocalCompactOverview.current) styles.title3 else styles.title2)
}

@Composable
internal fun OverviewDetail(text: String) {
    Text(text, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}

private fun format1(value: Double): String = String.format(Locale.ROOT, "%.1f", value)

private fun format2(value: Double): String = String.format(Locale.ROOT, "%.2f", value)
