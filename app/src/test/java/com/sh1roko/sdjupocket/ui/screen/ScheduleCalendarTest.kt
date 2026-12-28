package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.RuleKind
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleRules
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleUiState
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleWeekRequest
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleCalendarTest {
    @Test fun stalePagerCannotConsumeANewerSelectionOrAnotherTerm() {
        val autumn = AcademicTerm(2026, 1)
        val last = ScheduleWeekRequest(1)
        val current = ScheduleUiState(term = autumn, loaded = true, rulesReady = true, weekRequest = last)
        val count = current.totalWeeks
        assertNull(current.weekForPager(autumn, ScheduleWeekRequest(2), count))
        assertNull(current.weekForPager(autumn, ScheduleWeekRequest(1), count))
        assertNull(current.weekForPager(AcademicTerm(2026, 2), last, count))
        assertNull(current.weekForPager(autumn, last, count + 1))
        assertNull(current.copy(weekRequest = null).weekForPager(autumn, last, count))
        assertNull(current.copy(locating = true).weekForPager(autumn, last, count))
        assertEquals(1, current.weekForPager(autumn, last, count))
    }

    @Test fun pagerWaitsForRulesAndUsesTheCurrentWeekLimit() {
        val request = ScheduleWeekRequest(60)
        val state = ScheduleUiState(loaded = true, rulesReady = true, weekRequest = request)
        val count = state.totalWeeks
        assertNull(state.copy(rulesReady = false).weekForPager(state.term, request, count))
        assertNull(state.copy(loaded = false).weekForPager(state.term, request, count))
        assertEquals(count, state.weekForPager(state.term, request, count))
    }

    @Test fun aNewWeekCountKeepsTheSelectedOrVisibleWeekOnlyWithinTheSameCalendar() {
        val first = Semester.Legacy.firstMonday
        fun model(weeks: Int) = ScheduleUiState(
            loaded = true, rulesReady = true, term = AcademicTerm(2026, 1),
            schedule = ScheduleIndex.Builder(Semester(first, weeks)).build(),
        )
        val saved = model(16)
        val more = model(18)
        assertEquals(6, more.retainedWeek(saved.copy(weekRequest = ScheduleWeekRequest(6)), 3))
        assertEquals(6, more.retainedWeek(saved, 6))
        assertEquals(16, saved.retainedWeek(more, 18))
        assertNull(more.retainedWeek(saved.copy(loaded = false), 6))
        assertNull(more.retainedWeek(saved.copy(origin = ScheduleOrigin.MANUAL), 6))
        assertNull(more.retainedWeek(saved.copy(term = AcademicTerm(2026, 2)), 6))
        val shifted = ScheduleIndex.Builder(Semester(first.plusWeeks(1), 16)).build()
        assertNull(more.retainedWeek(saved.copy(schedule = shifted), 6))
    }

    @Test fun aShortCacheWaitsForItsRefreshBeforeFallingBackToTheFirstWeek() {
        val first = LocalDate.of(2026, 9, 14)
        val next = first.plusWeeks(15)
        fun schedule(weeks: Int) = ScheduleIndex.Builder(Semester(first, weeks)).build()
        val cache = ScheduleUiState(loaded = true, rulesReady = true, refreshing = true, schedule = schedule(15))
        assertEquals(15, cache.weekToOpen(next.minusDays(1)))
        assertNull(cache.weekToOpen(next))
        assertEquals(16, cache.copy(schedule = schedule(16), refreshing = false).weekToOpen(next))
        assertEquals(1, cache.copy(refreshing = false).weekToOpen(next))
    }

    @Test fun openingAWeekBeyondTheOfficialCalendarWaitsForLocalRules() {
        val extra = ScheduleRule(RuleKind.Add, weekday = 1, slot = 1, weeks = setOf(19), name = "实训")
        val state = ScheduleUiState(loaded = true, rulesReady = true, rules = ScheduleRules(listOf(extra)))
        val day = state.semester.mondayOf(19)
        assertNull(state.copy(rulesReady = false).weekToOpen(day))
        assertNull(state.copy(loaded = false).weekToOpen(day))
        assertEquals(19, state.weekToOpen(day))
        assertEquals(1, state.weekToOpen(day.plusWeeks(1)))
    }

    @Test fun monthCountsMatchTimetableEntriesWithOverlapsAndDisplayRules() {
        val first = Semester.Legacy.firstMonday.toString()
        val schedule = ScheduleIndex.Builder().apply {
            add(first, 1, "连堂", "", "08:10", "11:30")
            add(first, 1, "重叠", "", "10:00", "11:30")
            add(first, 1, "隐藏", "", "14:20", "15:50")
            add(first, 2, "周次错误", "", "12:30", "14:00")
        }.build()
        val rules = ScheduleRules(listOf(
            ScheduleRule(RuleKind.Hide, target = "隐藏"),
            ScheduleRule(RuleKind.Edit, target = "连堂", name = "改名"),
            ScheduleRule(RuleKind.Add, weekday = 7, slot = 1, span = 2, weeks = setOf(1, 2), name = "周末"),
            ScheduleRule(RuleKind.Add, weekday = 2, slot = 2, weeks = setOf(1), name = "停用", enabled = false),
        ))
        val month = YearMonth.of(2026, 9)
        val calendar = TeachingMonth(month, schedule, rules)
        assertEquals(listOf(2, 0, 0, 0, 0, 0, 1), calendar.weeks.first().days.map { it.lessons })
        assertEquals(3, calendar.teachingDays)
        assertEquals(4, calendar.lessonCount)
        for (week in calendar.weeks) {
            val grid = schedule.weekDays(week.number, rules)
            assertEquals(grid.map { day -> day.cells.sumOf { it.entries.size } }, week.days.map { it.lessons })
        }
        assertEquals(3, TeachingMonth(month, schedule, ScheduleRules.Empty).lessonCount)
    }

    @Test fun sharedWeekRepeatsDailyMarkersButNeverDoubleCountsMonthlyTotals() {
        val schedule = ScheduleIndex.Builder().apply {
            add("2026-12-31", 16, "年末", "", "08:10", "09:40")
            repeat(6) { add("2027-01-01", 16, "课程$it", "", "10:00", "11:30") }
        }.build()
        val december = TeachingMonth(YearMonth.of(2026, 12), schedule, ScheduleRules.Empty)
        val january = TeachingMonth(YearMonth.of(2027, 1), schedule, ScheduleRules.Empty)
        val shared = listOf(0, 0, 0, 1, 6, 0, 0)
        assertEquals(shared, december.weeks.last().days.map { it.lessons })
        assertEquals(shared, january.weeks.first().days.map { it.lessons })
        assertEquals(1, december.teachingDays)
        assertEquals(1, december.lessonCount)
        assertEquals(1, january.teachingDays)
        assertEquals(6, january.lessonCount)
    }

    @Test fun extendedSecondTermIncludesOnlyItsOwnCustomCourses() {
        val term = Semester(LocalDate.of(2027, 2, 22), 18)
        val index = ScheduleIndex.Builder(term).build()
        val lesson = ScheduleRule(RuleKind.Add, weekday = 7, slot = 1, weeks = setOf(21), name = "实践")
        val rules = ScheduleRules(listOf(lesson, lesson.copy(term = term.firstMonday.toString())), term)
        val july = TeachingMonth(YearMonth.of(2027, 7), index, rules)
        assertEquals(21, july.weeks.last().number)
        assertEquals(1, july.weeks.last().days.last().lessons)
        assertEquals(1, july.lessonCount)
        assertEquals(0, TeachingMonth(YearMonth.of(2027, 3), index, rules).teachingDays)
    }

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
