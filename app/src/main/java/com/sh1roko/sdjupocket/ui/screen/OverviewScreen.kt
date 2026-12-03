package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import com.sh1roko.sdjupocket.ui.component.FeatureAccent
import com.sh1roko.sdjupocket.ui.component.FeatureCardHeader
import com.sh1roko.sdjupocket.ui.theme.ElectricityIcon
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import com.sh1roko.sdjupocket.ui.viewmodel.OverviewUiState
import com.sh1roko.sdjupocket.ui.viewmodel.OverviewViewModel
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleViewModel
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.BankCards
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Locale

/**
 * 概览页（M6）：姓名/学号 + 今日课表 + 宿舍电量 + 校园卡，全部真实数据。
 * 刷新按钮并行刷新四块，任一失败只显示在该卡片里。
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun OverviewScreen(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    onOpenSchedule: () -> Unit = {},
    onOpenElectricity: () -> Unit = {},
    onOpenCard: () -> Unit = {},
    scrollUnderTopBar: Boolean = false,
    viewModel: OverviewViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsState()

    LaunchedEffect(Unit) {
        viewModel.onScreenShown()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(top = if (scrollUnderTopBar) 0.dp else contentPadding.calculateTopPadding())
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (scrollUnderTopBar) {
            Spacer(Modifier.height((contentPadding.calculateTopPadding() - 12.dp).coerceAtLeast(0.dp)))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (state.userName.isEmpty()) "同学你好" else "你好，" + state.userName,
                    style = MiuixTheme.textStyles.title2,
                    color = MiuixTheme.colorScheme.onBackground,
                )
                if (state.loginName.isNotBlank()) OverviewDetail(state.loginName)
            }
            Button(
                onClick = { viewModel.refresh() },
                enabled = !state.loading,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(MiuixIcons.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(if (state.loading) "刷新中" else "刷新")
                }
            }
        }

        state.error?.let { error ->
            Text(
                text = error,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.error,
            )
        }

        TodayScheduleCard(state, onOpenSchedule)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth >= 580.dp && LocalDensity.current.fontScale <= 1.25f) 2 else 1
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                maxItemsInEachRow = columns,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ElectricitySummary(Modifier.weight(1f).fillMaxRowHeight(), state, onOpenElectricity)
                CampusCardSummary(Modifier.weight(1f).fillMaxRowHeight(), state, onOpenCard)
            }
        }
        Spacer(Modifier.height(contentPadding.calculateBottomPadding()))
    }
}

@Composable
private fun TodayScheduleCard(state: OverviewUiState, onOpen: () -> Unit) {
    OverviewCard("今日课表", TabScheduleIcon, FeatureAccent.Study, onOpen) {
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
    OverviewCard("宿舍电量", ElectricityIcon, FeatureAccent.Electricity, onOpen, modifier) {
        when {
            state.roomNo.isBlank() -> {
                Text("填写房间号", style = MiuixTheme.textStyles.title3, color = MiuixTheme.colorScheme.primary)
                OverviewDetail("配置后查看剩余电量与可用天数")
            }
            state.electricityAvailable -> {
                Text("${format1(state.remainingKwh)} 度", style = MiuixTheme.textStyles.title2)
                OverviewDetail(state.estimatedDays?.let { "按 7 天用量还能用 ${format1(it)} 天" } ?: "数据不足，无法估算可用天数")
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
    OverviewCard("校园卡", MiuixIcons.BankCards, FeatureAccent.Wallet, onOpen, modifier) {
        if (state.cardAvailable) {
            Text("¥${format2(state.cardBalance)}", style = MiuixTheme.textStyles.title2)
            OverviewDetail("今日消费 ¥${format2(state.todaySpend)}")
            OverviewDetail("基于本地流水，可能不完整")
        } else {
            OverviewDetail(state.cardError ?: "暂无校园卡数据")
        }
    }
}

@Composable
private fun OverviewCard(
    title: String,
    icon: ImageVector,
    accent: FeatureAccent,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen),
        insideMargin = PaddingValues(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FeatureCardHeader(title, icon, accent, navigates = true)
            Spacer(Modifier.height(2.dp))
            content()
        }
    }
}

@Composable
private fun OverviewDetail(text: String) {
    Text(text, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}

private fun format1(value: Double): String = String.format(Locale.ROOT, "%.1f", value)

private fun format2(value: Double): String = String.format(Locale.ROOT, "%.2f", value)
