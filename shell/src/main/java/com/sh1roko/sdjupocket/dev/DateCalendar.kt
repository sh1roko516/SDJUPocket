package com.sh1roko.sdjupocket.dev

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.platform.runtime.PageNode
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.InkScrollPane
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.resultEntrance
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val spokenDate = DateTimeFormatter.ofPattern("yyyy年M月d日")
private val columnLabels = listOf("周次", "一", "二", "三", "四", "五", "六", "日")

internal class CalendarWeek(val number: Int, monday: LocalDate, counts: String) {
    val days = List(7) { monday.plusDays(it.toLong()) }
    val totals = if (counts.isEmpty()) null else counts.split(',').map(String::toInt)
}

internal class CalendarMonth(val month: YearMonth, weeks: List<CalendarWeek>) {
    val rows = weeks.filter { month in YearMonth.from(it.days.first())..YearMonth.from(it.days.last()) }
    val summary: String

    init {
        // Keep both copies of a week that crosses a month, but count each lesson only once.
        var days = 0
        var lessons = 0
        var unread = 0
        for (row in rows) {
            if (row.totals == null) {
                unread++
                continue
            }
            row.days.forEachIndexed { i, day ->
                if (YearMonth.from(day) == month && row.totals[i] > 0) {
                    days++
                    lessons += row.totals[i]
                }
            }
        }
        summary = when {
            unread == rows.size -> "尚未读取"
            unread > 0 -> "已读 $lessons 次课 · $unread 周未读"
            days == 0 -> "本月无课"
            else -> "${days} 天有课 · ${lessons} 次课"
        }
    }
}

@Composable
internal fun DateCalendar(node: PageNode.Calendar, action: ((String) -> Unit)?, insets: PaddingValues) {
    val weeks = remember(node.start, node.counts) {
        val start = LocalDate.parse(node.start)
        node.counts.mapIndexed { i, counts -> CalendarWeek(i + 1, start.plusWeeks(i.toLong()), counts) }
    }
    val today = LocalDate.now()
    val current = weeks.firstOrNull { today in it.days }
    val months = remember(weeks) {
        weeks.flatMap { it.days }.map(YearMonth::from).distinct().map { CalendarMonth(it, weeks) }
    }
    val selectedMonth = YearMonth.from(weeks[node.selected - 1].days.first())
    val index = months.indexOfFirst { it.month == selectedMonth }
    InkScrollPane(
        insets,
        Modifier.wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 600.dp)
            .fillMaxWidth().padding(horizontal = 12.dp),
        header = {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    node.label,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                )
                if (current != null) TopBarAction("回到本周", enabled = action != null) {
                    action?.invoke(current.number.toString())
                }
            }
        },
    ) { padding ->
        key(node.start, node.selected) {
            LazyColumn(
                state = rememberLazyListState(index),
                modifier = Modifier.fillMaxSize().resultEntrance(rise = 0.dp),
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 16.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(months, key = { it.month.toString() }) { month ->
                    AppCard(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(horizontal = 8.dp, vertical = 12.dp),
                    ) {
                        MonthHeader(month)
                        for (week in month.rows) {
                            CalendarWeekRow(month.month, week, node.selected == week.number, today, action)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthHeader(calendar: CalendarMonth) {
    val colors = MiuixTheme.colorScheme
    val month = calendar.month
    Row(
        Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("${month.year} 年 ${month.monthValue} 月", style = MiuixTheme.textStyles.title4, color = colors.onSurface)
        Text(
            calendar.summary,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.End,
            style = MiuixTheme.textStyles.footnote2,
            color = colors.onSurfaceVariantSummary,
        )
    }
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
    month: YearMonth,
    week: CalendarWeek,
    isSelected: Boolean,
    today: LocalDate,
    action: ((String) -> Unit)?,
) {
    val colors = MiuixTheme.colorScheme
    val days = week.days
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (isSelected) colors.primary.copy(alpha = .13f) else Color.Transparent)
            .clickable(enabled = action != null, role = Role.Button, onClickLabel = "查看课表") {
                action?.invoke(week.number.toString())
            }
            .clearAndSetSemantics {
                selected = isSelected
                contentDescription = buildString {
                    append("第 ${week.number} 周，")
                    append(days.first().format(spokenDate)).append("至").append(days.last().format(spokenDate))
                    if (today in days) append("，本周")
                    if (week.totals == null) append("，尚未读取")
                    else if (week.totals.none { it > 0 }) append("，无课")
                    else week.totals.forEachIndexed { i, count ->
                        if (count > 0) append("，周${columnLabels[i + 1]} $count 次课")
                    }
                }
            }
            .heightIn(min = 48.dp).padding(vertical = 4.dp),
    ) {
        Box(Modifier.weight(1f).heightIn(min = 32.dp), contentAlignment = Alignment.Center) {
            Text(
                week.number.toString(), style = MiuixTheme.textStyles.footnote1,
                color = colors.primary, fontWeight = FontWeight.Bold,
            )
        }
        for ((i, date) in days.withIndex()) {
            val count = week.totals?.get(i) ?: 0
            val isToday = date == today
            val outside = date.month != month.month && !isToday
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier.sizeIn(minWidth = 32.dp, minHeight = 32.dp)
                        .background(if (isToday) colors.primary else Color.Transparent, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        date.dayOfMonth.toString(),
                        style = MiuixTheme.textStyles.body1,
                        color = when {
                            isToday -> colors.onPrimary
                            outside -> colors.onSurfaceVariantSummary.copy(alpha = .55f)
                            else -> colors.onSurface
                        },
                        fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Normal,
                    )
                }
                if (count > 0) LessonDots(count, colors.primary.copy(alpha = if (outside) .4f else 1f))
            }
        }
    }
}

@Composable
private fun LessonDots(count: Int, color: Color) {
    if (count > 5) {
        Text("${count}次", style = MiuixTheme.textStyles.footnote2, color = color)
        return
    }
    Canvas(Modifier.fillMaxWidth().height(8.dp)) {
        val step = minOf(6.5.dp.toPx(), size.width / 5)
        val radius = step * .31f
        val start = center.x - (count - 1) * step / 2
        repeat(count) { drawCircle(color, radius, Offset(start + it * step, center.y)) }
    }
}
