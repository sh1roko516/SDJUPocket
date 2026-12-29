package com.sh1roko.sdjupocket.features.schedule

import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.ScheduleWindow
import java.time.LocalDate

/** One local window for the requested dates. A teaching-week clock is a local reader only. */
class ScheduleDays(
    val today: LocalDate,
    offsets: Set<Int>,
    val clockWeek: Boolean,
    private val calendar: SchoolCalendar = SchoolCalendar.Legacy,
) {
    init {
        require(offsets.all { it == 0 || it == 1 })
        require(offsets.isNotEmpty() || clockWeek)
    }

    val cards = offsets.sorted().map { today.plusDays(it.toLong()) }
    val first = if (clockWeek) today else cards.first()
    val includeTomorrow = cards.lastOrNull()?.isAfter(first) == true
    private val requested = (cards + first).distinct()
    val terms = requested.flatMap { listOf(calendar.current(it)) + calendar.adjacent(it) }.toSet()

    /** A fallback term matters only while the nominal semester cannot cover that date. */
    fun relevantTerms(window: ScheduleWindow): Set<AcademicTerm> = buildSet {
        for (date in requested) {
            val nominal = calendar.current(date)
            add(nominal)
            if (window.termFor(date) != nominal || window[date]?.covers(date) != true) {
                addAll(calendar.adjacent(date))
            }
        }
    }

    /** A local day on either side of a semester boundary never suppresses the other day's query. */
    fun schoolTerms(window: ScheduleWindow): Set<AcademicTerm> = buildSet {
        for (date in cards) {
            if (window.rulesUnavailable(date)) continue
            val day = window[date]
            if (day == null || day.origin == ScheduleOrigin.SCHOOL) add(window.termFor(date))
        }
    }
}
