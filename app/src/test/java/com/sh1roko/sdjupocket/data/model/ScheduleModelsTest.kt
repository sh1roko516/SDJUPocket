package com.sh1roko.sdjupocket.data.model

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class ScheduleModelsTest {

    @Test
    fun everyWeekHasSevenConsecutiveColumnsIncludingBothWeekendDays() {
        for (week in 1..Semester.Legacy.teachingWeeks) {
            val dates = Semester.Legacy.datesOf(week)
            assertEquals(7, dates.size)
            assertEquals((1..7).toList(), dates.map { it.dayOfWeek.value })
            assertEquals(Semester.Legacy.mondayOf(week), dates.first())
            assertEquals(Semester.Legacy.mondayOf(week + 1), dates.last().plusDays(1))
            assertEquals(List(7) { week }, dates.map { Semester.Legacy.weekOf(it) })
        }
    }

    @Test
    fun weekendColumnsRemainInPlaceAcrossMonthAndYearBoundaries() {
        val week = Semester.Legacy.weekOf(LocalDate.of(2027, 1, 1))
        val dates = Semester.Legacy.datesOf(week)
        assertEquals(LocalDate.of(2026, 12, 28), dates.first())
        assertEquals(LocalDate.of(2027, 1, 2), dates[5])
        assertEquals(LocalDate.of(2027, 1, 3), dates[6])
    }
}
