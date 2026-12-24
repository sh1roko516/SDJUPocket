package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.SegmentedTextSwitch
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleUiState
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val spokenDate = DateTimeFormatter.ofPattern("yyyy年M月d日")
private val columnLabels = listOf("周次", "一", "二", "三", "四", "五", "六", "日")

@Composable
internal fun ScheduleCalendarScreen(
    state: ScheduleUiState,
    selectedWeek: Int,
    onSelectTerm: (Int) -> Unit,
    retry: () -> Unit,
    onBack: () -> Unit,
    onSelectWeek: (Int) -> Unit,
) {
    val today = LocalDate.now()
    val semester = state.semester
    val thisWeek = semester.weekOf(today)
    val year = state.term.startYear
    InkScaffold(
        title = "教学日历",
        onBack = onBack,
        actions = {
            if (state.loaded && thisWeek in 1..state.totalWeeks) {
                TopBarAction("回到本周") { onSelectWeek(thisWeek) }
            }
        },
    ) { insets ->
        Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 600.dp).fillMaxSize().padding(horizontal = 12.dp)) {
                SegmentedTextSwitch(
                    options = listOf("第一学期", "第二学期"),
                    selectedIndex = state.term.number - 1,
                    onSelect = { onSelectTerm(it + 1) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    equalWidth = true,
                )
                val status = when {
                    !state.loaded -> ""
                    state.refreshing -> " · 更新中"
                    state.fromCache -> " · 离线"
                    else -> ""
                }
                Text(
                    text = "$year–${year + 1} 学年" +
                        if (state.loaded) " · 共 ${state.totalWeeks} 周$status" else "",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                )
                if (state.loaded) {
                    key(semester) {
                        CalendarMonths(semester, state.totalWeeks, selectedWeek, today, onSelectWeek)
                    }
                } else {
                    AppCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                        Text(state.error ?: "正在读取${state.term.label}课表…")
                        if (state.error != null) TopBarAction("重试", onClick = retry)
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarMonths(
    semester: Semester,
    totalWeeks: Int,
    selectedWeek: Int,
    today: LocalDate,
    onSelectWeek: (Int) -> Unit,
) {
    val months = remember(semester, totalWeeks) { teachingMonths(totalWeeks, semester) }
    val weekToShow = selectedWeek.coerceIn(1, totalWeeks)
    val initialMonth = YearMonth.from(semester.mondayOf(weekToShow))
    val index = months.indexOf(initialMonth).coerceAtLeast(0)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = index)
    LaunchedEffect(index) {
        if (list.firstVisibleItemIndex != index) list.scrollToItem(index)
    }
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(months, key = { it.toString() }) { month ->
            val weeks = remember(month, totalWeeks, semester) { month.teachingWeeks(totalWeeks, semester) }
            AppCard(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(horizontal = 8.dp, vertical = 12.dp),
            ) {
                MonthHeader(month)
                for (week in weeks) {
                    CalendarWeekRow(semester, month, week, weekToShow == week, today) { onSelectWeek(week) }
                }
            }
        }
    }
}

@Composable
private fun MonthHeader(month: YearMonth) {
    val colors = MiuixTheme.colorScheme
    Text(
        text = "${month.year} 年 ${month.monthValue} 月",
        style = MiuixTheme.textStyles.title4,
        color = colors.onSurface,
        modifier = Modifier.padding(start = 10.dp, top = 4.dp, bottom = 12.dp),
    )
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        for (label in columnLabels) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(label, style = MiuixTheme.textStyles.footnote2, color = colors.onSurfaceVariantSummary)
            }
        }
    }
}

@Composable
private fun CalendarWeekRow(
    semester: Semester,
    month: YearMonth,
    week: Int,
    isSelected: Boolean,
    today: LocalDate,
    onClick: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val dates = remember(semester, week) { semester.datesOf(week) }
    val isThisWeek = today in dates
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (isSelected) colors.primary.copy(alpha = 0.13f) else Color.Transparent)
            .clickable(role = Role.Button, onClickLabel = "查看课表", onClick = onClick)
            .clearAndSetSemantics {
                selected = isSelected
                contentDescription = "第 $week 周，${dates.first().format(spokenDate)}至${dates.last().format(spokenDate)}" +
                    if (isThisWeek) "，本周" else ""
            }
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Text(
                text = week.toString(),
                style = MiuixTheme.textStyles.footnote1,
                color = colors.primary,
                fontWeight = FontWeight.Bold,
            )
        }
        for (date in dates) {
            val isToday = date == today
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier.sizeIn(minWidth = 32.dp, minHeight = 32.dp)
                        .background(if (isToday) colors.primary else Color.Transparent, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = date.dayOfMonth.toString(),
                        style = MiuixTheme.textStyles.body1,
                        color = when {
                            isToday -> colors.onPrimary
                            date.month != month.month -> colors.onSurfaceVariantSummary.copy(alpha = 0.55f)
                            else -> colors.onSurface
                        },
                        fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}
