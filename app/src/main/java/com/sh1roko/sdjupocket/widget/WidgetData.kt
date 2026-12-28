package com.sh1roko.sdjupocket.widget

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleRules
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

internal data class WidgetAgenda(
    val now: LocalDateTime,
    val week: Int?,
    val days: List<List<ScheduleEntry>>,
    val tomorrow: ScheduleEntry?,
    val tomorrowCached: Boolean = true,
    val todayCached: Boolean = true,
) {
    val dayIndex = now.dayOfWeek.value - 1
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
        fun from(
            index: ScheduleIndex?,
            rules: ScheduleRules,
            now: LocalDateTime,
            separateTomorrow: Boolean = AcademicTerm.current(now.toLocalDate().plusDays(1)) != AcademicTerm.current(now.toLocalDate()),
            readAdjacent: (AcademicTerm, LocalDate) -> List<ScheduleEntry>? = { _, _ -> null },
        ): WidgetAgenda {
            val date = now.toLocalDate()
            val nextDate = date.plusDays(1)
            val nextTerm = AcademicTerm.current(nextDate)
            if (index == null) {
                val lessons = if (separateTomorrow) readAdjacent(nextTerm, nextDate) else null
                return WidgetAgenda(
                    now, null, List(7) { emptyList() }, lessons?.minByOrNull { it.startTime },
                    tomorrowCached = lessons != null, todayCached = false,
                )
            }
            val semester = index.semester
            val week = semester.weekOf(date)
            val days = semester.datesOf(week).map { rules.entriesOn(index, it).sortedBy { row -> row.startTime } }
            val lessons = when {
                separateTomorrow -> readAdjacent(nextTerm, nextDate)
                date.dayOfWeek.value == 7 -> rules.entriesOn(index, nextDate)
                else -> days[date.dayOfWeek.value]
            }
            return WidgetAgenda(
                now, week.takeIf { it in 1..maxOf(index.totalWeeks, rules.lastWeek) }, days,
                lessons?.minByOrNull { it.startTime }, tomorrowCached = lessons != null,
            )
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
