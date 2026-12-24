package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.data.model.Semester
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleCalendarTest {
    @Test fun calendarStartsAndEndsOnTeachingWeeks() {
        val months = teachingMonths(18, Semester.Legacy)
        assertEquals((9..12).map { YearMonth.of(2026, it) } + YearMonth.of(2027, 1), months)
        assertEquals(1..3, months.first().teachingWeeks(18, Semester.Legacy))
        assertEquals(16..18, months.last().teachingWeeks(18, Semester.Legacy))
        assertTrue(months.first().minusMonths(1).teachingWeeks(18, Semester.Legacy).isEmpty())
        assertTrue(months.last().plusMonths(1).teachingWeeks(18, Semester.Legacy).isEmpty())
    }

    @Test fun newYearAndThePreviousMondayOpenTheSameWeek() {
        val december = YearMonth.of(2026, 12)
        val january = december.plusMonths(1)
        val week = december.teachingWeeks(18, Semester.Legacy).last
        assertEquals(week, january.teachingWeeks(18, Semester.Legacy).first)
        assertEquals(december.atDay(28), Semester.Legacy.datesOf(week).first())
        assertEquals(january.atDay(3), Semester.Legacy.datesOf(week).last())
    }

    @Test fun everyDateAppearsOnceInItsOwnMonthEvenWhenTheSemesterIsExtended() {
        for (total in listOf(1, 3, 18, 21)) {
            val dates = teachingMonths(total, Semester.Legacy).flatMap { month ->
                month.teachingWeeks(total, Semester.Legacy).flatMap { week ->
                    Semester.Legacy.datesOf(week).filter { YearMonth.from(it) == month }
                }
            }
            assertEquals((0L until total * 7L).map { Semester.Legacy.firstMonday.plusDays(it) }, dates)
        }
    }
}
