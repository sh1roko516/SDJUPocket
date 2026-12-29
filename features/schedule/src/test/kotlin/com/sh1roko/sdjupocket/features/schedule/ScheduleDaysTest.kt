package com.sh1roko.sdjupocket.features.schedule

import com.sh1roko.sdjupocket.data.model.*
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class ScheduleDaysTest {
    private val sunday = LocalDate.of(2025, 8, 31)
    private val monday = sunday.plusDays(1)
    private val spring = AcademicTerm.current(sunday)
    private val autumn = AcademicTerm.current(monday)
    private val empty = ScheduleWindow(emptyMap())

    private fun table(first: LocalDate, origin: ScheduleOrigin, weeks: Int = 1, rows: List<ScheduleRule> = emptyList()) =
        ScheduleProjection(
            ScheduleLoadResult(ScheduleIndex.Builder(Semester(first, weeks)).build(), 1, true, origin = origin, localRules = rows),
            rows,
        )

    @Test fun tomorrowOnlyDoesNotReadOrRefreshTodayUnlessTheClockNeedsItsWeek() {
        val local = ScheduleWindow(mapOf(autumn to table(monday, ScheduleOrigin.ICS)))
        for (clock in listOf(false, true)) {
            val request = ScheduleDays(sunday, setOf(1), clock)
            assertEquals(if (clock) sunday else monday, request.first)
            assertEquals(clock, request.includeTomorrow)
            assertEquals(listOf(monday), request.cards)
            assertTrue(request.schoolTerms(local).isEmpty())
            assertEquals(setOf(autumn), request.schoolTerms(empty))
        }
        assertTrue(ScheduleDays(sunday, emptySet(), true).schoolTerms(empty).isEmpty())
    }

    @Test fun onlyRequestedSchoolTermsRefreshAndTheTwoDaysCanUseIndependentSources() {
        val request = ScheduleDays(sunday, setOf(0, 1), false)
        val manual = table(sunday.minusDays(6), ScheduleOrigin.MANUAL)
        val fall = table(monday, ScheduleOrigin.SCHOOL)
        assertEquals(setOf(spring, autumn), request.schoolTerms(empty))
        assertEquals(setOf(autumn), request.schoolTerms(ScheduleWindow(mapOf(spring to manual))))
        assertEquals(setOf(autumn), request.schoolTerms(ScheduleWindow(mapOf(spring to manual, autumn to fall))))
        assertTrue(request.schoolTerms(ScheduleWindow(mapOf(spring to manual, autumn to fall), setOf(autumn))).isEmpty())
        assertEquals(setOf(autumn), ScheduleDays(monday, setOf(0, 1), false).schoolTerms(empty))
    }

    @Test fun effectiveCalendarIncludesWeeksExtendedOnlyByLocalRules() {
        val first = sunday.minusDays(6)
        val extra = ScheduleRule(RuleKind.Add, term = first.toString(), name = "实验", weekday = 1, slot = 1, weeks = setOf(2))
        val projected = table(first, ScheduleOrigin.MANUAL, rows = listOf(extra))
        val window = ScheduleWindow(mapOf(spring to projected))
        assertEquals(2, projected.calendar.teachingWeeks)
        assertEquals("实验", window.entriesOn(monday)!!.single().name)
        assertTrue(ScheduleDays(sunday, setOf(0, 1), true).schoolTerms(window).isEmpty())
        assertEquals(1, projected.schedule.semester.teachingWeeks)
    }

    @Test fun aCoveredDayIgnoresTheAlternativeTermButAFallbackTracksBoth() {
        val date = monday.plusWeeks(6)
        val days = ScheduleDays(date, setOf(0), clockWeek = true)
        val current = table(monday, ScheduleOrigin.MANUAL, weeks = 7)
        val other = table(date, ScheduleOrigin.ICS)
        val both = setOf(spring, autumn)
        assertEquals(both, days.terms)
        assertEquals(both, days.relevantTerms(empty))
        assertEquals(both, days.relevantTerms(ScheduleWindow(mapOf(spring to other))))
        val window = ScheduleWindow(mapOf(autumn to current, spring to other))
        assertEquals(setOf(autumn), days.relevantTerms(window))
        val lastDay = date.plusDays(6)
        val two = ScheduleDays(lastDay, setOf(0, 1), clockWeek = false)
        assertEquals(both, two.relevantTerms(window))
    }

    @Test fun earlyStartRefreshesTheTermOwningTheDate() {
        val early = table(sunday.minusDays(6), ScheduleOrigin.SCHOOL, weeks = 14)
        val window = ScheduleWindow(mapOf(autumn to early))
        assertEquals(setOf(autumn), ScheduleDays(sunday, setOf(0), false).schoolTerms(window))
    }
}
