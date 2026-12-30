package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.data.local.OverviewOption
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.campusTimeZone
import com.sh1roko.sdjupocket.ui.component.LoadingHint
import com.sh1roko.sdjupocket.ui.component.MetricText
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import com.sh1roko.sdjupocket.ui.viewmodel.CourseDay
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val scheduleTimestamp = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT)

internal fun formatScheduleTime(millis: Long, zone: ZoneId = campusTimeZone): String = if (millis <= 0L) ""
    else Instant.ofEpochMilli(millis).atZone(zone).format(scheduleTimestamp)

internal fun List<ScheduleOrigin>.sourceLabel() = joinToString(" + ") { it.title }

private fun String.lessonTime(): LocalTime? = try {
    LocalTime.parse(trim().take(5))
} catch (_: DateTimeParseException) {
    null
}

internal data class LessonStatus(val title: String, val detail: String = "")

internal fun lessonStatus(entries: List<ScheduleEntry>, now: LocalTime, tomorrow: Boolean): LessonStatus {
    if (entries.isEmpty()) return if (tomorrow) LessonStatus("明天没课") else LessonStatus("今天没课", "好好休息")
    val count = "共 ${entries.size} 节课"
    if (tomorrow) return LessonStatus("首节 ${entries.first().startTime} · ${entries.first().name}", count)
    fun ScheduleEntry.where(): String = place.trim().substringAfterLast(' ').let { if (it.isEmpty()) "" else " · $it" }
    var upcoming: LessonStatus? = null
    var complete = true
    for (entry in entries) {
        val start = entry.startTime.lessonTime()
        val end = entry.endTime.lessonTime()
        if (start == null || end == null || start >= end) {
            complete = false
            continue
        }
        if (now >= start && now < end) {
            val done = Duration.between(start, now).seconds * 100 / Duration.between(start, end).seconds
            return LessonStatus("上课中 · ${entry.name}", "${entry.startTime}-${entry.endTime} · $done%${entry.where()}")
        }
        if (now < start && upcoming == null) {
            val minutes = Duration.between(now, start).minusNanos(1).toMinutes() + 1
            val left = if (minutes >= 60) "${minutes / 60} 小时 ${minutes % 60} 分钟后" else "$minutes 分钟后"
            upcoming = LessonStatus("下一节 ${entry.startTime} · ${entry.name}", left + entry.where())
        }
    }
    return upcoming ?: if (complete) LessonStatus("今天的课已结束", count) else LessonStatus(count, "部分上课时间未标注")
}

@Composable
internal fun TodayScheduleCard(
    day: CourseDay?, clock: State<Instant>, options: OverviewOptions, onOpen: (() -> Unit)?,
    tomorrow: Boolean = false, zone: ZoneId = campusTimeZone,
) {
    OverviewCard(if (tomorrow) "明日课表" else "今日课表", TabScheduleIcon, onOpen) {
        if (day == null) {
            LoadingHint("正在读取课表")
            return@OverviewCard
        }
        if (day.error != null) {
            OverviewDetail(day.error)
            return@OverviewCard
        }
        val now = if (tomorrow) LocalTime.MIDNIGHT else clock.value.atZone(zone).toLocalTime()
        val status = if (day.missingSchool != null) {
            // A partial projection cannot tell us the user has no more classes today.
            LessonStatus(if (day.entries.isEmpty()) "本地暂无课程" else "本地共 ${day.entries.size} 节课", day.missingSchool)
        } else lessonStatus(day.entries, now, tomorrow)
        val compact = LocalCompactOverview.current
        MetricText(
            if (compact) status.title.replaceFirst(" · ", "\n") else status.title,
            style = if (compact) MiuixTheme.textStyles.body1 else MiuixTheme.textStyles.title3,
        )
        if (status.detail.isNotBlank()) OverviewDetail(status.detail)
        if (day.origins.any { it != ScheduleOrigin.SCHOOL }) OverviewDetail(day.origins.sourceLabel())
        if (day.cachedAt != null && day.cachedAt > 0L) {
            val prefix = if (compact) "教务缓存更新于\n" else "教务缓存 · 更新于 "
            OverviewDetail(prefix + formatScheduleTime(day.cachedAt, zone))
        }
        if (options[OverviewOption.Courses] && day.entries.isNotEmpty()) {
            val courses = if (!tomorrow && options[OverviewOption.Remaining]) {
                day.entries.filter { course -> course.endTime.lessonTime()?.let { it > now } != false }
            } else day.entries
            if (courses.isNotEmpty()) {
                Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    courses.forEach { CourseTimelineRow(it, options, compact) }
                }
            }
        }
    }
}

@Composable
private fun CourseTimelineRow(course: ScheduleEntry, options: OverviewOptions, compact: Boolean) {
    val colors = MiuixTheme.colorScheme
    @Composable fun TimeBadge() {
        Box(Modifier.background(colors.primary.copy(alpha = 0.10f), RoundedCornerShape(8.dp))) {
            Text(
                if (options[OverviewOption.EndTime] && course.endTime.isNotBlank()) {
                    course.startTime + (if (compact) "–" else "\n") + course.endTime
                } else course.startTime,
                modifier = if (compact) Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                    else Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                style = MiuixTheme.textStyles.footnote1,
                color = colors.primary,
            )
        }
    }
    @Composable fun Details() {
        Text(course.name, style = MiuixTheme.textStyles.footnote1)
        val details = listOfNotNull(
            course.place.trim().let { if (options[OverviewOption.FullPlace]) it else it.substringAfterLast(' ') }
                .takeIf { it.isNotBlank() },
            course.teacher.takeIf { options[OverviewOption.Teacher] && it.isNotBlank() },
        )
        if (details.isNotEmpty()) OverviewDetail(details.joinToString(if (compact) "\n" else " · "))
        if (options[OverviewOption.LessonNote] && course.note.isNotBlank()) OverviewDetail(course.note)
    }
    if (compact) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            TimeBadge()
            Details()
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimeBadge()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) { Details() }
        }
    }
}
