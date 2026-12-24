package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewLayout
import com.sh1roko.sdjupocket.ui.viewmodel.AcademicViewModel
import com.sh1roko.sdjupocket.ui.screen.station.StationCount
import com.sh1roko.sdjupocket.ui.theme.TabOverviewIcon
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.ui.component.FeatureCardHeader
import com.sh1roko.sdjupocket.ui.screen.study.deadlineLabel
import com.sh1roko.sdjupocket.ui.screen.study.AssignmentCountdown
import androidx.compose.runtime.State
import androidx.compose.runtime.snapshotFlow
import java.time.Instant
import com.sh1roko.sdjupocket.ui.component.rememberCampusClock
import com.sh1roko.sdjupocket.ui.theme.ElectricityIcon
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import com.sh1roko.sdjupocket.ui.viewmodel.OverviewUiState
import com.sh1roko.sdjupocket.ui.viewmodel.OverviewViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.StudyUiState
import com.sh1roko.sdjupocket.ui.viewmodel.StudyViewModel
import com.sh1roko.sdjupocket.ui.component.AppCard
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.BankCards
import top.yukonga.miuix.kmp.icon.extended.Tasks
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Locale

/**
 * Render only configured cards. Keep page loads independent of lazy item composition.
 */
@Composable
internal fun OverviewScreen(
    layout: OverviewLayout,
    onOpen: (Destination) -> Unit,
    modifier: Modifier = Modifier,
    academic: AcademicViewModel = viewModel(),
    active: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(),
    onOpenSchedule: () -> Unit = {},
    onOpenHomework: () -> Unit = {},
    onOpenElectricity: () -> Unit = {},
    onOpenCard: () -> Unit = {},
    scrollUnderTopBar: Boolean = false,
    viewModel: OverviewViewModel = viewModel(),
    studyViewModel: StudyViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val visible = layout.visible
    val clock = rememberCampusClock(active && visible.any { it == OverviewItem.Homework ||
        it == OverviewItem.Clock || it == OverviewItem.Schedule || it == OverviewItem.Exams })
    LaunchedEffect(active, visible, viewModel, studyViewModel, academic) {
        if (!active) return@LaunchedEffect
        viewModel.onScreenShown(visible)
        if (OverviewItem.Homework in visible) studyViewModel.loadIfNeeded()
        if (OverviewItem.Exams in visible && academic.exams.value.needsRefresh()) academic.loadExams()
        if (OverviewItem.Plan in visible && academic.plan.value.needsRefresh()) academic.loadPlan()
        if (OverviewItem.Schedule in visible) snapshotFlow { clock.value }.collect { viewModel.onClockTick() }
    }
    val scroll = rememberLazyListState()
    val stationVisible by remember {
        derivedStateOf { scroll.layoutInfo.visibleItemsInfo.any { it.key == OverviewItem.Station.id } }
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 612.dp && LocalDensity.current.fontScale <= 1.25f
        val rows = remember(visible, wide) { overviewRows(visible, wide) }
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
            if (visible.isEmpty()) item {
                OverviewCard("自定义概览页", TabOverviewIcon, { onOpen(Destination.OverviewSettings) }) {
                    OverviewDetail("所有卡片均已隐藏，点此选择要显示的卡片")
                }
            }
            items(rows, key = { it.first().id }) { row ->
                val card = row.first()
                when {
                    row.size == 2 -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach {
                            if (it == OverviewItem.Electricity) ElectricitySummary(Modifier.weight(1f), state, onOpenElectricity)
                            else CampusCardSummary(Modifier.weight(1f), state, onOpenCard)
                        }
                    }
                    card == OverviewItem.Clock -> ClockSummary(clock, state.semester)
                    card == OverviewItem.Schedule -> TodayScheduleCard(state, onOpenSchedule)
                    card == OverviewItem.Homework -> HomeworkSummary(studyViewModel.state.collectAsState().value, clock, onOpenHomework)
                    card == OverviewItem.Exams -> ExamSummary(academic.exams.collectAsState().value, clock) {
                        onOpen(Destination.ExamsAndGrades)
                    }
                    card == OverviewItem.Plan -> PlanSummaryCard(academic.plan.collectAsState().value) {
                        onOpen(Destination.TrainingPlan)
                    }
                    card == OverviewItem.Electricity -> ElectricitySummary(Modifier, state, onOpenElectricity)
                    card == OverviewItem.Card -> CampusCardSummary(Modifier, state, onOpenCard)
                    card == OverviewItem.Station -> Box(Modifier.fillMaxWidth()) {
                        StationCount(active && stationVisible) { count, hint ->
                            OverviewCard(card.title, card.icon, { onOpen(Destination.Station) }) {
                                Text(count, style = MiuixTheme.textStyles.title3)
                                OverviewDetail(hint)
                            }
                        }
                    }
                }
            }
        }
    }
}

// Preserve the tablet pair only if the user kept these two summaries adjacent.
internal fun overviewRows(visible: List<OverviewItem>, wide: Boolean): List<List<OverviewItem>> {
    val compact = setOf(OverviewItem.Electricity, OverviewItem.Card)
    return buildList {
        var i = 0
        while (i < visible.size) {
            val first = visible[i++]
            if (wide && first in compact && visible.getOrNull(i) in compact) add(listOf(first, visible[i++]))
            else add(listOf(first))
        }
    }
}

@Composable
private fun HomeworkSummary(state: StudyUiState, clock: State<Instant>, onOpen: () -> Unit) {
    val now by clock
    val pending = state.pendingAssignments(now)
    val next = pending?.minByOrNull { it.deadline }
    OverviewCard("作业", MiuixIcons.Tasks, onOpen) {
        when {
            !state.connected -> OverviewDetail(state.accountMessage ?: "登录学习通后查看待交作业")
            next != null -> {
                Text(next.title, style = MiuixTheme.textStyles.title3)
                if (next.course.isNotBlank()) OverviewDetail(next.course)
                AssignmentCountdown(next, now)
                OverviewDetail(next.deadlineLabel())
                OverviewDetail("${pending.size} 项待交")
                state.assignmentError?.let { OverviewDetail(it) }
            }
            state.assignmentError != null -> OverviewDetail(state.assignmentError)
            pending != null -> OverviewDetail("暂无待交作业")
            else -> OverviewDetail("正在读取作业…")
        }
    }
}

@Composable
private fun TodayScheduleCard(state: OverviewUiState, onOpen: () -> Unit) {
    OverviewCard("今日课表", TabScheduleIcon, onOpen) {
        if (state.todayTitle != "今日课表") Text(state.todayTitle, style = MiuixTheme.textStyles.title3)
        if (state.todayDetail.isNotBlank()) OverviewDetail(state.todayDetail)
        if (state.scheduleFromCache && state.scheduleUpdatedAt > 0L) {
            OverviewDetail("离线数据 · 更新于 ${ScheduleViewModel.formatUpdatedAt(state.scheduleUpdatedAt)}")
        }
        state.scheduleError?.let {
            Text(it, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.error)
        }
        if (state.todayCourses.isNotEmpty()) {
            Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.todayCourses.forEach { CourseTimelineRow(it) }
            }
        }
    }
}

@Composable
private fun CourseTimelineRow(course: ScheduleEntry) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.background(colors.primary.copy(alpha = 0.10f), RoundedCornerShape(8.dp))) {
            Text(
                course.startTime,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                style = MiuixTheme.textStyles.footnote1,
                color = colors.primary,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(course.name, style = MiuixTheme.textStyles.footnote1)
            if (course.place.isNotBlank()) OverviewDetail(course.place.trim().substringAfterLast(' '))
        }
    }
}

@Composable
private fun ElectricitySummary(modifier: Modifier, state: OverviewUiState, onOpen: () -> Unit) {
    OverviewCard("宿舍电量", ElectricityIcon, onOpen, modifier) {
        when {
            state.roomNo.isBlank() -> {
                Text("填写房间号", style = MiuixTheme.textStyles.title3, color = MiuixTheme.colorScheme.primary)
                OverviewDetail("配置后查看剩余电量与可用天数")
            }
            state.electricityAvailable -> {
                Text("${format1(state.remainingKwh)} 度", style = MiuixTheme.textStyles.title2)
                OverviewDetail(state.estimatedDays?.let { "按历史用量预计还能用 ${format1(it)} 天" } ?: "数据不足，无法估算可用天数")
            }
            else -> {
                Text(if (state.loading) "正在读取…" else "暂无用电数据", style = MiuixTheme.textStyles.title3)
                if (!state.loading) OverviewDetail(state.electricityError ?: "点开详情或刷新重试")
            }
        }
        if (state.roomNo.isNotBlank()) OverviewDetail("房间号 ${state.roomNo}")
    }
}

@Composable
private fun CampusCardSummary(modifier: Modifier, state: OverviewUiState, onOpen: () -> Unit) {
    OverviewCard("校园卡", MiuixIcons.BankCards, onOpen, modifier) {
        if (state.cardAvailable) {
            Text(state.cardBalance?.let { "¥${format2(it)}" } ?: "暂无余额数据", style = MiuixTheme.textStyles.title2)
            OverviewDetail("今日消费 ¥${format2(state.todaySpend)}")
            OverviewDetail("基于本地流水，可能不完整")
        } else {
            OverviewDetail(state.cardError ?: "暂无校园卡数据")
        }
    }
}

@Composable
internal fun OverviewCard(
    title: String,
    icon: ImageVector,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    AppCard(
        modifier = modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen),
        insideMargin = PaddingValues(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
