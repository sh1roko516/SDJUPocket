package com.sh1roko.sdjupocket.extensions

import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.ScheduleWindow
import java.time.LocalDate

/** Host-only display data. In particular, never retain a schedule entry, account, rule or source ID. */
internal class WeekLesson(val name: String, val place: String, val start: String, val end: String)
internal class WeekDayDisplay(
    val date: LocalDate,
    val known: Boolean,
    val omitted: Int,
    val items: List<WeekLesson>,
    val partial: Boolean = false,
)

internal class WeekDisplay(
    val today: LocalDate,
    val days: List<WeekDayDisplay> = emptyList(),
    val notice: String? = null,
) {
    companion object {
        val example by lazy {
            val monday = LocalDate.of(2027, 1, 4)
            WeekDisplay(monday.plusDays(2), List(7) { index ->
                val lessons = when (index) {
                    0, 3 -> listOf(WeekLesson("示例物理", "实验楼 302", "08:10", "09:40"))
                    2 -> listOf(
                        WeekLesson("示例数学", "教学楼 101", "10:00", "11:30"),
                        WeekLesson("示例设计", "创意工坊", "14:20", "15:50"),
                    )
                    else -> emptyList()
                }
                WeekDayDisplay(monday.plusDays(index.toLong()), true, 0, lessons)
            })
        }
    }
}

private const val MAX_PER_DAY = 16
private val minute = Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]")

/** Monday through Sunday in campus time. Only the host chooses today, never the package. */
internal fun ScheduleWindow.displayWeek(today: LocalDate): WeekDisplay = projectWeek(today) { date ->
    val source = this[date]?.takeIf { it.covers(date) }
    projectDay(date, source?.entriesOn(date), partial = source?.includesSchool == true && !source.hasSchoolData)
}

internal fun projectWeek(today: LocalDate, read: (LocalDate) -> WeekDayDisplay): WeekDisplay {
    val monday = today.minusDays(today.dayOfWeek.value - 1L)
    return WeekDisplay(today, List(7) { offset -> read(monday.plusDays(offset.toLong())) })
}

/** Match the SDK even on days with no entries, malformed titles, ties or overflow. */
internal fun projectDay(date: LocalDate, entries: List<ScheduleEntry>?, partial: Boolean = false): WeekDayDisplay {
    if (entries == null) return WeekDayDisplay(date, false, 0, emptyList())
    val items = mutableListOf<WeekLesson>()
    var omitted = 0
    val key = date.toString()
    // The schedule service supplies stable time order, preserving priority for equal start times.
    for (entry in entries) {
        if (entry.date != key || !minute.matches(entry.startTime) || !minute.matches(entry.endTime) ||
            entry.startTime >= entry.endTime) continue
        val name = visibleCourseName(entry.name)
        if (name.isBlank()) continue
        if (items.size < MAX_PER_DAY) {
            items += WeekLesson(name, visibleCourseName(entry.place), entry.startTime, entry.endTime)
        } else omitted++
    }
    return WeekDayDisplay(date, true, omitted, items, partial = partial)
}
