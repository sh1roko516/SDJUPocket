package com.sh1roko.sdjupocket.data.model

/**
 * One index per cached response. Repeated lessons share their text and times across dates.
 * Sort and match time slots on the repository thread. Only requested days expand into entries.
 */
class ScheduleIndex private constructor(
    private val days: Map<String, List<Occurrence>>,
    val totalWeeks: Int,
    val size: Int,
) {
    private data class Lesson(val name: String, val place: String, val start: String, val end: String) {
        val slot = ScheduleEntry.slotOf(start)
        val span = ScheduleEntry.spanOf(start, end)
    }

    private data class Occurrence(val week: Int, val lesson: Lesson)

    fun entriesOn(date: String): List<ScheduleEntry> =
        days[date].orEmpty().map { (week, lesson) ->
            ScheduleEntry(
                date, lesson.name, lesson.place, lesson.start, lesson.end, week,
                lesson.slot, lesson.span,
            )
        }

    /** Only the rule picker needs the catalog, not the week pager. */
    fun courseNames(): List<String> = buildSet {
        for (week in 1..totalWeeks) for (date in Semester.datesOf(week)) {
            days[date.toString()].orEmpty().filter { it.week == week }.forEach { add(it.lesson.name) }
        }
    }.sorted()

    class Builder {
        private val lessons = hashMapOf<Lesson, Lesson>()
        private val days = mutableMapOf<String, MutableList<Occurrence>>()
        private var totalWeeks = Semester.TOTAL_WEEKS
        private var size = 0

        fun add(date: String, week: Int, name: String, place: String, start: String, end: String) {
            val lesson = Lesson(name, place, start, end)
            val shared = lessons.getOrPut(lesson) { lesson }
            days.getOrPut(date) { mutableListOf() }.add(Occurrence(week, shared))
            totalWeeks = maxOf(totalWeeks, week)
            size++
        }

        fun build(): ScheduleIndex {
            val order = compareBy<Occurrence>({ it.lesson.slot }, { it.lesson.start })
            return ScheduleIndex(days.mapValues { it.value.sortedWith(order) }, totalWeeks, size)
        }
    }

    companion object {
        val Empty = ScheduleIndex(emptyMap(), Semester.TOTAL_WEEKS, 0)
    }
}
