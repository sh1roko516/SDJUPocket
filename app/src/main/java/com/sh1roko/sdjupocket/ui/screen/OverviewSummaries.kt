package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewOption
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.data.remote.jwgl.Exam
import com.sh1roko.sdjupocket.data.remote.jwgl.ExamGroup
import com.sh1roko.sdjupocket.data.remote.jwgl.TrainingPlan
import com.sh1roko.sdjupocket.ui.component.AnimatedReading
import com.sh1roko.sdjupocket.ui.component.AppCard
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
private val time12 = DateTimeFormatter.ofPattern("a h:mm", Locale.CHINA)
private val secondFormat = DateTimeFormatter.ofPattern(":ss", Locale.CHINA)
private val dateFormat = DateTimeFormatter.ofPattern("M月d日  EEEE", Locale.CHINA)

private const val digits = "零一二三四五六七八九"

private fun chineseClockTime(time: LocalTime): String = buildString {
    append(if (time.hour < 12) "上午 " else "下午 ")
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
    val format = if (options[OverviewOption.Hour24]) time24 else time12
    return format.format(time) + if (options[OverviewOption.Seconds]) secondFormat.format(time) else ""
}

@Composable
internal fun ClockSummary(active: Boolean, semester: Semester?, options: OverviewOptions) {
    AppCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(18.dp)) {
        ClockFace(active, options, semester)
    }
}

@Composable
internal fun ClockFace(active: Boolean, options: OverviewOptions, semester: Semester?) {
    // Keep second ticks local. Course and assignment summaries run on the slower page clock.
    val seconds = options[OverviewOption.Seconds]
    val instant by rememberCampusClock(active, if (seconds) 1_000L else 60_000L)
    val now = instant.atZone(ZoneId.systemDefault())
    val week = semester?.let { it.weekOf(now.toLocalDate()).takeIf { n -> n in 1..it.teachingWeeks } }
    val colors = MiuixTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val dialSize = if (maxWidth < 260.dp) 56.dp else 76.dp
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val time = clockTime(now.toLocalTime(), options)
                val reading: @Composable (String) -> Unit = { value ->
                    BasicText(
                        value,
                        style = MiuixTheme.textStyles.title1.copy(
                            fontWeight = FontWeight.Medium, color = colors.primary, fontFeatureSettings = "tnum",
                        ),
                        maxLines = 1, softWrap = false,
                        autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 40.sp, stepSize = 1.sp),
                    )
                }
                if (options[OverviewOption.ClockMotion]) AnimatedReading(time, reading) else reading(time)
                val details = listOfNotNull(
                    if (options[OverviewOption.Date]) dateFormat.format(now) else null,
                    if (options[OverviewOption.Week] && week != null) "第 $week 周" else null,
                )
                if (details.isNotEmpty()) OverviewDetail(details.joinToString("  ·  "))
            }
            if (options[OverviewOption.Dial]) Canvas(Modifier.size(dialSize)) {
                val radius = size.minDimension / 2
                drawCircle(colors.primary.copy(alpha = 0.09f))
                repeat(12) { index ->
                    rotate(index * 30f) {
                        drawCircle(colors.primary.copy(alpha = if (index % 3 == 0) 1f else 0.4f),
                            if (index % 3 == 0) 2.dp.toPx() else 1.dp.toPx(), Offset(center.x, radius * 0.17f))
                    }
                }
                rotate((now.hour % 12) * 30f + now.minute * 0.5f) {
                    drawLine(colors.onSurface, center, Offset(center.x, radius * 0.57f), 4.dp.toPx(), StrokeCap.Round)
                }
                rotate(now.minute * 6f) {
                    drawLine(colors.primary, center, Offset(center.x, radius * 0.32f), 3.dp.toPx(), StrokeCap.Round)
                }
                if (seconds) rotate(now.second * 6f) {
                    drawLine(colors.primary, Offset(center.x, radius * 1.16f), Offset(center.x, radius * 0.24f),
                        1.dp.toPx(), StrokeCap.Round)
                }
                drawCircle(colors.primary, 3.dp.toPx())
            }
        }
    }
}

private val datePattern = Regex("""(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})""")
private val timePattern = Regex("""(\d{1,2})[:：](\d{2})""")

internal fun upcomingExams(groups: List<ExamGroup>, now: LocalDateTime): List<Exam> =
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
    }.sortedBy { it.second }.map { it.first }

@Composable
private fun AcademicStatus(state: AcademicState<*>) {
    when {
        state.data == null -> OverviewDetail(state.error ?: "正在读取教务数据…")
        state.error != null -> OverviewDetail(state.error + " · " + state.updated.orEmpty())
    }
}

@Composable
internal fun ExamSummary(state: AcademicState<List<ExamGroup>>, clock: State<Instant>, options: OverviewOptions, onOpen: () -> Unit) {
    OverviewCard(OverviewItem.Exams.title, OverviewItem.Exams.icon, onOpen) {
        state.data?.let { groups ->
            val now by clock
            val pending = remember(groups, now) { upcomingExams(groups, now.atZone(ZoneId.of("Asia/Shanghai")).toLocalDateTime()) }
            val next = pending.firstOrNull()
            if (next == null) OverviewDetail("暂无待参加的考试")
            else {
                Text(next.title, style = MiuixTheme.textStyles.title3)
                Text(next.time.ifBlank { "时间待公布" }, color = MiuixTheme.colorScheme.primary)
                if (options[OverviewOption.ExamPlace]) OverviewDetail(next.place.ifBlank { "地点待公布" })
                OverviewDetail(listOf(next.type.takeIf { options[OverviewOption.ExamType] }.orEmpty(), "共 ${pending.size} 场待参加").filter { it.isNotBlank() }.joinToString(" · "))
            }
        }
        AcademicStatus(state)
    }
}

@Composable
internal fun PlanSummaryCard(state: AcademicState<TrainingPlan>, options: OverviewOptions, onOpen: () -> Unit) {
    OverviewCard(OverviewItem.Plan.title, OverviewItem.Plan.icon, onOpen) {
        state.data?.let { plan ->
            val totals = plan.totals
            Text(totals.passed.ifBlank { "—" } + " / " + totals.required.ifBlank { "—" } + " 学分",
                style = MiuixTheme.textStyles.title2)
            if (options[OverviewOption.Progress]) CreditBar(totals)
            if (options[OverviewOption.PlanName]) OverviewDetail(plan.title)
            val details = listOfNotNull(
                totals.taking.takeIf { it.isNotBlank() }?.let { "在读 $it 学分" },
                totals.failed.takeIf { it.isNotBlank() }?.let { "未完成 $it 学分" },
            )
            if (options[OverviewOption.CreditDetails] && details.isNotEmpty()) OverviewDetail(details.joinToString(" · "))
        }
        AcademicStatus(state)
    }
}
