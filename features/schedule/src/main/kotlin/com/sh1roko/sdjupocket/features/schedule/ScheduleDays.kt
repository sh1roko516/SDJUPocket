package com.sh1roko.sdjupocket.features.schedule

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.ScheduleWindow
import java.time.LocalDate

/** One local window for the requested dates. A teaching-week clock is a local reader only. */
class ScheduleDays(val today: LocalDate, offsets: Set<Int>, val clockWeek: Boolean) {
    init {
        require(offsets.all { it == 0 || it == 1 })
        require(offsets.isNotEmpty() || clockWeek)
    }

    val cards = offsets.sorted().map { today.plusDays(it.toLong()) }
    val first = if (clockWeek) today else cards.first()
    val includeTomorrow = cards.lastOrNull()?.isAfter(first) == true
    val terms = (cards + first).flatMap { listOfNotNull(AcademicTerm.current(it), adjacentTerm(it)) }.toSet()

    /** A local day on either side of a semester boundary never suppresses the other day's query. */
    fun schoolTerms(window: ScheduleWindow): Set<AcademicTerm> = buildSet {
        for (date in cards) {
            if (window.rulesUnavailable(date)) continue
            val day = window[date]
            if (day == null || day.origin == ScheduleOrigin.SCHOOL) add(window.termFor(date))
        }
    }
}
