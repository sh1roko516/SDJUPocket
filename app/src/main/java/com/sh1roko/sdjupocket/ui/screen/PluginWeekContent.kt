package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sh1roko.sdjupocket.extensions.WeekDayDisplay
import com.sh1roko.sdjupocket.extensions.WeekDisplay
import com.sh1roko.sdjupocket.extensions.WeekLesson
import java.time.LocalDate
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun PluginWeekContent(week: WeekDisplay?) {
    // Each keyed card keeps only its day choice while a refresh replaces the guarded data.
    var choice by remember { mutableStateOf<Pair<LocalDate, Int>?>(null) }
    if (week == null) {
        OverviewDetail("正在读取本周离线课表")
        return
    }
    week.notice?.let {
        OverviewDetail(it)
        return
    }
    val selected = choice?.takeIf { it.first == week.today }?.second ?: (week.today.dayOfWeek.value - 1)
    val day = week.days.getOrNull(selected)
    if (day == null) {
        OverviewDetail("暂无本周离线课表")
        return
    }
    // Only the tab tint animates. Never retain an outgoing lesson or snapshot across revocation.
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        WeekTabs(week, selected) { choice = week.today to it }
        OverviewDetail(day.label(day.date == week.today))
        if (day.known) {
            if (day.partial) OverviewDetail("部分来源暂不可用，仅显示已读取的课程")
            day.items.forEach { WeekLessonRow(it) }
            if (day.omitted > 0) OverviewDetail("另有 ${day.omitted} 次课，请在课表页查看")
        }
    }
}

private fun WeekDayDisplay.label(today: Boolean): String {
    val weekday = "一二三四五六日"[date.dayOfWeek.value - 1]
    val count = items.size + omitted
    val summary = when {
        !known -> "暂无离线数据"
        partial -> "已读取 $count 次课"
        count == 0 -> "无课"
        else -> "$count 次课"
    }
    return "${date.monthValue}月${date.dayOfMonth}日 · ${if (today) "今天" else "周$weekday"} · $summary"
}

@Composable
private fun WeekTabs(week: WeekDisplay, selected: Int, select: (Int) -> Unit) {
    val colors = MiuixTheme.colorScheme
    val styles = MiuixTheme.textStyles
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Keep all seven dates in one row. On narrow layouts open the strip around the selected day.
        val cell = maxOf(maxWidth / 7, 40.dp, with(density) { 32.sp.toDp() })
        val target = with(density) { (cell * selected + (cell - maxWidth) / 2).roundToPx().coerceAtLeast(0) }
        val scroll = rememberScrollState(target)
        LaunchedEffect(scroll, target) { scroll.animateScrollTo(target) }
        Row(Modifier.fillMaxWidth().horizontalScroll(scroll).selectableGroup()) {
            week.days.forEachIndexed { index, day ->
                val active = selected == index
                val today = day.date == week.today
                val tint by animateColorAsState(
                    if (active) colors.primary.copy(alpha = 0.13f) else Color.Transparent,
                    tween(160), label = "week day",
                )
                val ink = if (active || today) colors.primary else colors.onSurface
                Column(
                    Modifier.width(cell).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                        .background(tint).selectable(active, role = Role.Tab) { select(index) }
                        .clearAndSetSemantics { contentDescription = day.label(today) }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        if (today) "今" else "一二三四五六日"[index].toString(),
                        style = styles.footnote2,
                        color = if (today || active) colors.primary else colors.onSurfaceVariantSummary,
                    )
                    Text(
                        day.date.dayOfMonth.toString(), style = styles.body1, color = ink,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    )
                    val dot = when {
                        day.items.isNotEmpty() -> colors.primary
                        !day.known || day.partial -> colors.onSurfaceVariantSummary
                        else -> Color.Transparent
                    }
                    Box(Modifier.size(5.dp).background(dot, CircleShape))
                }
            }
        }
    }
}

@Composable
private fun WeekLessonRow(lesson: WeekLesson) {
    val colors = MiuixTheme.colorScheme
    val modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}
    if (LocalCompactOverview.current) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("${lesson.start} – ${lesson.end}", style = MiuixTheme.textStyles.footnote1, color = colors.primary)
            Text(lesson.name, style = MiuixTheme.textStyles.body1)
            if (lesson.place.isNotBlank()) OverviewDetail(lesson.place)
        }
        return
    }
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "${lesson.start}\n${lesson.end}",
            modifier = Modifier.background(colors.primary.copy(alpha = 0.10f), RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 5.dp),
            style = MiuixTheme.textStyles.footnote1,
            color = colors.primary,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(lesson.name, style = MiuixTheme.textStyles.body1)
            if (lesson.place.isNotBlank()) OverviewDetail(lesson.place)
        }
    }
}
