package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.contracts.academic.Exam
import com.sh1roko.sdjupocket.contracts.academic.ExamGroup
import com.sh1roko.sdjupocket.contracts.academic.TrainingPlan
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewOption
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.extensions.PluginNode
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.LoadingHint
import com.sh1roko.sdjupocket.ui.component.MetricText
import com.sh1roko.sdjupocket.ui.component.rememberCampusClock
import com.sh1roko.sdjupocket.ui.screen.academic.CreditBar
import com.sh1roko.sdjupocket.ui.theme.ElectricityIcon
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import com.sh1roko.sdjupocket.ui.theme.TabStudyIcon
import com.sh1roko.sdjupocket.ui.viewmodel.AcademicState
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.BankCards
import top.yukonga.miuix.kmp.icon.extended.Notes
import top.yukonga.miuix.kmp.icon.extended.Recent
import top.yukonga.miuix.kmp.icon.extended.Store
import top.yukonga.miuix.kmp.icon.extended.Tasks
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val OverviewItem.icon: ImageVector
    get() = when (this) {
        OverviewItem.Clock -> MiuixIcons.Recent
        OverviewItem.Schedule -> TabScheduleIcon
        OverviewItem.Homework -> MiuixIcons.Tasks
        OverviewItem.Exams -> MiuixIcons.Notes
        OverviewItem.Electricity -> ElectricityIcon
        OverviewItem.Card -> MiuixIcons.BankCards
        OverviewItem.Station -> MiuixIcons.Store
        OverviewItem.Plan -> TabStudyIcon
    }

private val time24 = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
private val time12 = DateTimeFormatter.ofPattern("h:mm", Locale.CHINA)
private val secondFormat = DateTimeFormatter.ofPattern(":ss", Locale.CHINA)
private val fullDateFormat = DateTimeFormatter.ofPattern("yyyy年M月d日  EEEE", Locale.CHINA)
private val dateFormat = DateTimeFormatter.ofPattern("M月d日  EEEE", Locale.CHINA)
private val weekdayFormat = DateTimeFormatter.ofPattern("EEEE", Locale.CHINA)

private const val digits = "零一二三四五六七八九"

private fun dayPeriod(time: LocalTime): String = when (time.hour) {
    in 0..4 -> "凌晨"
    in 5..7 -> "早上"
    in 8..11 -> "上午"
    12 -> "中午"
    in 13..16 -> "下午"
    in 17..18 -> "傍晚"
    else -> "晚上"
}

private fun chineseClockTime(time: LocalTime): String = buildString {
    append(dayPeriod(time)).append(' ')
    when (val hour = time.hour % 12) {
        0 -> append("十二")
        2 -> append("两")
        10 -> append("十")
        11 -> append("十一")
        else -> append(digits[hour])
    }
    append('点')
    val minute = time.minute
    when {
        minute == 0 -> append('整')
        minute < 10 -> append('零').append(digits[minute])
        else -> {
            if (minute >= 20) append(digits[minute / 10])
            append('十')
            if (minute % 10 != 0) append(digits[minute % 10])
        }
    }
}

internal fun clockTime(time: LocalTime, options: OverviewOptions): String {
    if (options[OverviewOption.ChineseClock]) return chineseClockTime(time)
    val label = if (options[OverviewOption.Hour24]) time24.format(time) else dayPeriod(time) + " " + time12.format(time)
    return label + if (options[OverviewOption.Seconds]) secondFormat.format(time) else ""
}

@Composable
internal fun ClockSummary(active: Boolean, semester: Semester?, options: OverviewOptions, zone: ZoneId) {
    AppCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(if (LocalCompactOverview.current) 12.dp else 18.dp)) {
        ClockFace(active, options, semester, zone)
    }
}

@Composable
internal fun ClockFace(active: Boolean, options: OverviewOptions, semester: Semester?, zone: ZoneId) {
    // Keep second ticks local. Course and assignment summaries run on the slower page clock.
    val seconds = options[OverviewOption.Seconds]
    val instant by rememberCampusClock(active, if (seconds) 1_000L else 60_000L)
    // Keep the personal clock on device time. Teaching weeks follow the same date as the timetable.
    val now = instant.atZone(ZoneId.systemDefault())
    val week = semester?.let { it.weekOf(instant.atZone(zone).toLocalDate()).takeIf { n -> n in 1..it.teachingWeeks } }
        ?.takeIf { options[OverviewOption.Week] }?.let { "第 $it 周" }
    val reading = clockTime(now.toLocalTime(), options)
    val motion = active && options[OverviewOption.ClockMotion]
    val showDial = options[OverviewOption.Dial]
    val left = options[OverviewOption.DialLeft]
    val animateHands = active && options[OverviewOption.HandMotion]
    if (LocalCompactOverview.current) {
        // The animated text needs the entire cell, especially in Chinese or 12-hour seconds mode.
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ClockReading(reading, motion)
            val date = now.toLocalDate().takeIf { options[OverviewOption.Date] }
            if (date != null || week != null || showDial) {
                CompactClockDetails(date, options[OverviewOption.Year], week, left) {
                    if (showDial) ClockDial(now.toLocalTime(), seconds, animateHands, 50.dp)
                }
            }
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val dialSize = if (maxWidth < 260.dp) 56.dp else 76.dp
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showDial && left) ClockDial(now.toLocalTime(), seconds, animateHands, dialSize)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                ClockReading(reading, motion)
                val details = listOfNotNull(
                    when {
                        !options[OverviewOption.Date] -> null
                        options[OverviewOption.Year] -> fullDateFormat.format(now)
                        else -> dateFormat.format(now)
                    },
                    week,
                )
                if (details.isNotEmpty()) OverviewDetail(details.joinToString("  ·  "))
            }
            if (showDial && !left) ClockDial(now.toLocalTime(), seconds, animateHands, dialSize)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompactClockDetails(date: LocalDate?, year: Boolean, week: String?, left: Boolean, dial: @Composable () -> Unit) {
    // Wrap the dial as a unit if enlarged text leaves too little room for the calendar.
    FlowRow(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (left) dial()
        Column {
            if (date != null) {
                if (year) OverviewDetail("${date.year}年")
                OverviewDetail("${date.monthValue}月${date.dayOfMonth}日")
                OverviewDetail(weekdayFormat.format(date))
            }
            if (week != null) OverviewDetail(week)
        }
        if (!left) dial()
    }
}

private val datePattern = Regex("""(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})""")
private val timePattern = Regex("""(\d{1,2})[:：](\d{2})""")

internal fun upcomingExams(groups: List<ExamGroup>, now: LocalDateTime) = examStarts(groups, now).map { it.first }

internal fun examStarts(groups: List<ExamGroup>, now: LocalDateTime): List<Pair<Exam, LocalDateTime>> =
    groups.filterNot { it.finished }.flatMap { it.entries }.mapNotNull { exam ->
        val date = datePattern.find(exam.time)?.groupValues?.let {
            runCatching { LocalDate.of(it[1].toInt(), it[2].toInt(), it[3].toInt()) }.getOrNull()
        } ?: return@mapNotNull exam to LocalDateTime.MAX
        val times = timePattern.findAll(exam.time).mapNotNull {
            runCatching { LocalTime.of(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }.getOrNull()
        }.toList()
        val end = times.getOrNull(1) ?: LocalTime.MAX
        if (!date.atTime(end).isAfter(now)) return@mapNotNull null
        exam to date.atTime(times.firstOrNull() ?: LocalTime.MAX)
    }.sortedBy { it.second }

@Composable
private fun AcademicStatus(state: AcademicState<*>) {
    when {
        state.data == null && state.error == null -> LoadingHint("正在读取教务数据")
        state.data == null -> OverviewDetail(state.error.orEmpty())
        state.error != null -> OverviewDetail(state.error + " · " + state.updated.orEmpty())
        state.loading && state.updated != null -> OverviewDetail("更新中 · 缓存于 ${state.updated}")
    }
}

private val builtInExamLayout = PluginNode.ExamSummary()
private val seatLabels = setOf("座位号", "座位", "座号", "座位号码", "座次")

/** Project only user-visible fields. A presentation controls grouping, never the source or visibility. */
internal fun Exam.detailLines(
    options: OverviewOptions,
    totalOnLastRow: Int?,
    compact: Boolean,
    presentation: PluginNode.ExamSummary? = null,
): List<String> {
    val separator = if (compact) "\n" else " · "
    return (presentation ?: builtInExamLayout).details.mapNotNull { fields ->
        fields.mapNotNull { field ->
            when (field) {
                "place" -> if (options[OverviewOption.ExamPlace]) place.ifBlank { "地点待公布" } else null
                "seat" -> if (options[OverviewOption.ExamSeat]) this.fields.entries.firstOrNull {
                    it.key.trim() in seatLabels && it.value.isNotBlank()
                }?.let { "座位号 ${it.value}" } else null
                "type" -> type.takeIf { options[OverviewOption.ExamType] && it.isNotBlank() }
                "count" -> totalOnLastRow?.let { "共 $it 场待参加" }
                else -> error("Unknown exam field")
            }
        }.takeIf { it.isNotEmpty() }?.joinToString(separator)
    }
}

@Composable
internal fun ExamSummary(
    state: AcademicState<List<ExamGroup>>, clock: State<Instant>, options: OverviewOptions, onOpen: (() -> Unit)?,
    zone: ZoneId = ServiceLocator.schoolCalendar.zone,
    presentation: PluginNode.ExamSummary? = null,
) {
    OverviewCard(OverviewItem.Exams.title, OverviewItem.Exams.icon, onOpen) {
        val compact = LocalCompactOverview.current
        state.data?.let { groups ->
            val now by clock
            val pending = remember(groups, now, zone) { upcomingExams(groups, now.atZone(zone).toLocalDateTime()) }
            if (pending.isEmpty()) OverviewDetail("暂无待参加的考试")
            val shown = pending.take(if (options[OverviewOption.MoreExams]) 3 else 1)
            shown.forEachIndexed { i, exam ->
                if (i > 0) Spacer(Modifier.height(4.dp))
                MetricText(exam.title, style = MiuixTheme.textStyles.title3)
                val time = exam.time.ifBlank { "时间待公布" }
                if (compact) Text(time, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.primary)
                else Text(time, color = MiuixTheme.colorScheme.primary)
                val total = pending.size.takeIf { i == shown.lastIndex }
                val details = remember(exam, options, total, compact, presentation) {
                    exam.detailLines(options, total, compact, presentation)
                }
                details.forEach { OverviewDetail(it) }
            }
        }
        AcademicStatus(state)
    }
}

internal fun creditGap(required: String, passed: String): String? {
    val amount = Regex("""\d{1,6}(?:\.\d{1,6})?""")
    if (!amount.matches(required) || !amount.matches(passed)) return null
    val total = required.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: return null
    val earned = passed.toBigDecimalOrNull()?.takeIf { it.signum() >= 0 } ?: return null
    return (total - earned).max(java.math.BigDecimal.ZERO).stripTrailingZeros().toPlainString()
}

@Composable
internal fun PlanSummaryCard(state: AcademicState<TrainingPlan>, options: OverviewOptions, onOpen: (() -> Unit)?) {
    OverviewCard(OverviewItem.Plan.title, OverviewItem.Plan.icon, onOpen) {
        state.data?.let { plan ->
            val totals = plan.totals
            val compact = LocalCompactOverview.current
            val separator = if (compact) "\n" else " · "
            val passed = totals.passed.ifBlank { "—" }
            val required = totals.required.ifBlank { "—" }
            if (compact) {
                MetricText("$passed 学分", style = MiuixTheme.textStyles.title3)
                OverviewDetail("要求 $required 学分")
            } else MetricText("$passed / $required 学分", style = MiuixTheme.textStyles.title2)
            if (options[OverviewOption.Progress]) CreditBar(totals)
            val progress = buildList {
                if (options[OverviewOption.Percent]) totals.fraction?.takeIf { it.isFinite() }?.let {
                    add(String.format(Locale.ROOT, "已完成 %.1f%%", it * 100))
                }
                if (options[OverviewOption.CreditGap]) creditGap(totals.required, totals.passed)?.let {
                    add(if (it == "0") "总学分已达标" else "总学分还差 $it")
                }
            }
            if (progress.isNotEmpty()) OverviewDetail(progress.joinToString(separator))
            if (options[OverviewOption.PlanName]) OverviewDetail(plan.title)
            val details = listOfNotNull(
                totals.taking.takeIf { it.isNotBlank() }?.let { "在读 $it 学分" },
                totals.failed.takeIf { it.isNotBlank() }?.let { "未完成 $it 学分" },
            )
            if (options[OverviewOption.CreditDetails] && details.isNotEmpty()) OverviewDetail(details.joinToString(separator))
        }
        AcademicStatus(state)
    }
}
