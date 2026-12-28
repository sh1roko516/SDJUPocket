package com.sh1roko.sdjupocket.widget

import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleRules
import com.sh1roko.sdjupocket.data.model.ScheduleWindow
import com.sh1roko.sdjupocket.data.repository.dailyElectricityUsage
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val clockFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

/** Leave both 18dp insets, the title row and its gap intact even when the host is short. */
internal fun dayRowCount(heightDp: Int, fontScale: Float): Int {
    val scale = fontScale.coerceAtLeast(1f)
    val available = heightDp - 36 - (20 * scale + 4)
    return (available / (24 * scale)).toInt().coerceIn(1, 5)
}

internal class WidgetAgenda private constructor(
    val now: LocalDateTime,
    val week: Int?,
    private val projected: List<List<ScheduleEntry>?>,
    tomorrowEntries: List<ScheduleEntry>?,
) {
    val dayIndex = now.dayOfWeek.value - 1
    val days = projected.map { it.orEmpty() }
    fun cached(day: Int) = projected[day] != null
    val todayCached = cached(dayIndex)
    val tomorrowCached = tomorrowEntries != null
    val tomorrow = tomorrowEntries?.firstOrNull()
    val today = days[dayIndex]
    private val time = now.format(clockFormat)
    val remaining = today.filter { it.endTime.take(5) > time }
    val next = remaining.firstOrNull() ?: tomorrow
    fun nextLesson(includeTomorrow: Boolean) = if (includeTomorrow) next else remaining.firstOrNull()
    fun ongoing(lesson: ScheduleEntry) = lesson.date == now.toLocalDate().toString() &&
        time >= lesson.startTime.take(5) && time < lesson.endTime.take(5)

    /** Keep the current or upcoming class visible, then fill remaining space with earlier lessons. */
    fun visibleToday(count: Int, hideFinished: Boolean = false): List<ScheduleEntry> {
        if (hideFinished) return remaining.take(count)
        val first = today.indexOfFirst { it.endTime.take(5) > time }.let { if (it < 0) today.size else it }
        return today.drop(minOf(first, (today.size - count).coerceAtLeast(0))).take(count)
    }

    fun cell(day: Int, slot: Int): List<ScheduleEntry> =
        days[day].filter { slot in it.slot until it.slot + it.span }

    fun nextChange(): LocalDateTime {
        val date = now.toLocalDate()
        return today.asSequence().flatMap { sequenceOf(it.startTime, it.endTime) }
            .mapNotNull { runCatching { date.atTime(java.time.LocalTime.parse(it.take(5))) }.getOrNull() }
            .filter { it > now }.minOrNull() ?: date.plusDays(1).atStartOfDay()
    }

    companion object {
        /** Each date uses the same term selection and rules as the other offline readers. */
        fun from(
            window: ScheduleWindow,
            now: LocalDateTime,
            wholeWeek: Boolean = true,
            includeTomorrow: Boolean = true,
        ): WidgetAgenda {
            val date = now.toLocalDate()
            val week = window[date]?.takeIf { it.covers(date) }?.schedule?.semester?.weekOf(date)
            return project(now, week, wholeWeek, includeTomorrow, window::entriesOn)
        }

        /** The gallery has a single fictional timetable and no account window. */
        fun from(index: ScheduleIndex, rules: ScheduleRules, now: LocalDateTime): WidgetAgenda {
            val week = index.semester.weekOf(now.toLocalDate()).takeIf { it in 1..maxOf(index.totalWeeks, rules.lastWeek) }
            return project(now, week, wholeWeek = true, includeTomorrow = true) { date ->
                rules.entriesOn(index, date).sortedBy { it.startTime }
            }
        }

        private fun project(
            now: LocalDateTime,
            week: Int?,
            wholeWeek: Boolean,
            includeTomorrow: Boolean,
            entriesOn: (LocalDate) -> List<ScheduleEntry>?,
        ): WidgetAgenda {
            val today = now.dayOfWeek.value - 1
            val monday = now.toLocalDate().minusDays(today.toLong())
            val days = List(7) { day ->
                if (wholeWeek || day == today || (includeTomorrow && day == today + 1)) {
                    entriesOn(monday.plusDays(day.toLong()))
                } else null
            }
            val tomorrow = when {
                !includeTomorrow -> null
                today == 6 -> entriesOn(monday.plusWeeks(1))
                else -> days[today + 1]
            }
            return WidgetAgenda(now, week, days, tomorrow)
        }
    }
}

internal data class WidgetPower(val balance: Double, val date: String, val yesterday: Double?) {
    companion object {
        fun from(reading: ElecReading?, recent: List<ElecReading>, today: LocalDate): WidgetPower? {
            val value = reading?.balance?.takeIf { it.isFinite() } ?: return null
            val usage = dailyElectricityUsage(recent.filter { it.roomId == reading.roomId && it.date <= today.toString() })
            return WidgetPower(value, reading.date, usage[today.minusDays(1).toString()])
        }
    }
}

internal data class WidgetData(
    val agenda: WidgetAgenda? = null,
    val power: WidgetPower? = null,
    val roomConfigured: Boolean = false,
    val hidden: String? = null,
)

internal data class WeekCellText(val label: String, val description: String)

/**
 * RemoteViews repeats each spanning lesson in every occupied slot. Keep the entire
 * grid bounded even when an imported calendar contains hundreds of overlapping events.
 */
internal fun weekCellText(matches: List<ScheduleEntry>, showPlace: Boolean): WeekCellText {
    val first = matches.firstOrNull() ?: return WeekCellText("", "")
    val label = when {
        matches.size > 1 -> first.name.prefix(4, "") + " +" + (matches.size - 1)
        showPlace && first.place.isNotBlank() ->
            first.name.prefix(40) + "\n" + first.place.trim().substringAfterLast(' ').prefix(30)
        else -> first.name.prefix(40)
    }
    val spoken = 3
    val description = matches.joinToString("，", limit = spoken, truncated = "另有${matches.size - spoken}门课") {
        val name = it.name.prefix(40)
        if (showPlace && it.place.isNotBlank()) name + " " + it.place.prefix(30) else name
    }
    return WeekCellText(label, description)
}

private fun String.prefix(limit: Int, suffix: String = "…"): String {
    if (length <= limit || codePointCount(0, length) <= limit) return this
    return substring(0, offsetByCodePoints(0, limit)) + suffix
}
