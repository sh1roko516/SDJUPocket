package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleRules
import com.sh1roko.sdjupocket.data.model.Semester
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

internal val DAY_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d")

/**
 * Keep the window still through a normal swipe. If a long drag or jump goes
 * farther, move it just enough to cover both pages currently on screen.
 */
internal fun weekWindowCenter(idle: Int, current: Int, offset: Float): Int = when {
    current > idle && (current - idle > 1 || offset > 0f) -> current
    current < idle && (idle - current > 1 || offset < 0f) -> current
    else -> idle
}

/** Keep the window bounded even when Pager requests speculative pages. Never defer a visible week. */
internal inline fun shouldBuildWeek(page: Int, center: Int, neighbours: Int, neededNow: () -> Boolean): Boolean {
    if (page !in (center - 1)..(center + 1)) return false
    // Once warm, avoid observing drag state in every composed page.
    return neighbours == 2 || (neighbours == 1 && page > center) || neededNow()
}

internal data class ScheduleCell(val slot: Int, val span: Int, val entries: List<ScheduleEntry>) {
    val entry get() = entries.firstOrNull()
}

internal data class ScheduleDay(
    val date: LocalDate,
    val cells: List<ScheduleCell>,
) {
    val label: String = date.format(DAY_FORMAT)
}

internal fun ScheduleIndex.weekDays(week: Int, rules: ScheduleRules = ScheduleRules.Empty): List<ScheduleDay> =
    semester.datesOf(week).map { date ->
        val entries = rules.entriesOn(this, date).filter { it.weekIndex == week }
        // Connected overlaps share one tappable block. Keep every course accessible in details.
        val cells = buildList {
            var slot = 1
            var next = 0
            while (slot <= ScheduleEntry.TIME_SLOTS.size) {
                val first = next
                var end = slot + 1
                while (next < entries.size && entries[next].slot < end) {
                    val entry = entries[next++]
                    end = maxOf(end, entry.slot + entry.span).coerceAtMost(ScheduleEntry.TIME_SLOTS.size + 1)
                }
                add(ScheduleCell(slot, end - slot, entries.subList(first, next)))
                slot = end
            }
        }
        ScheduleDay(date, cells)
    }

/** Month boundaries come from teaching weeks, even when a whole week has no lessons. */
internal fun teachingMonths(totalWeeks: Int, semester: Semester): List<YearMonth> {
    val last = YearMonth.from(semester.mondayOf(totalWeeks).plusDays(6))
    return generateSequence(YearMonth.from(semester.firstMonday)) { it.plusMonths(1) }
        .takeWhile { it <= last }
        .toList()
}

internal fun YearMonth.teachingWeeks(totalWeeks: Int, semester: Semester): IntRange =
    maxOf(1, semester.weekOf(atDay(1)))..minOf(totalWeeks, semester.weekOf(atEndOfMonth()))

internal class CalendarDay(val date: LocalDate, val lessons: Int)
internal class CalendarWeek(val number: Int, val days: List<CalendarDay>)

/** Build counts for one lazy month, without building the timetable grid or retaining course details. */
internal class TeachingMonth(val month: YearMonth, schedule: ScheduleIndex, rules: ScheduleRules) {
    val weeks: List<CalendarWeek>
    val teachingDays: Int
    val lessonCount: Int

    init {
        val semester = schedule.semester
        val totalWeeks = maxOf(schedule.totalWeeks, rules.lastWeek)
        var days = 0
        var lessons = 0
        weeks = month.teachingWeeks(totalWeeks, semester).map { week ->
            CalendarWeek(week, semester.datesOf(week).map { date ->
                val count = rules.entriesOn(schedule, date).count { it.weekIndex == week }
                // Adjacent months share a complete week, but never share its totals.
                if (count > 0 && YearMonth.from(date) == month) {
                    days++
                    lessons += count
                }
                CalendarDay(date, count)
            })
        }
        teachingDays = days
        lessonCount = lessons
    }
}
