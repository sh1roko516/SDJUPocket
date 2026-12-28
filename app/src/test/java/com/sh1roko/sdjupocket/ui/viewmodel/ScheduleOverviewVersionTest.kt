package com.sh1roko.sdjupocket.ui.viewmodel

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.repository.ScheduleRevisions
import com.sh1roko.sdjupocket.features.schedule.ScheduleDays
import java.time.LocalDate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleOverviewVersionTest {
    private val today = LocalDate.of(2025, 8, 31)
    private val tomorrow = today.plusDays(1)
    private val dates = ScheduleDays(today, setOf(0, 1), clockWeek = true)
    private val selected = ScheduleRevisions.Empty
    private val daily = CourseDays(dates = dates, sources = selected, rules = 1L)

    @Test fun aPausedWindowCannotDrawAnOldClassOnItsFirstFrameBack() {
        assertTrue(daily.current(today, selected, 1L))
        assertFalse(daily.current(tomorrow, selected, 1L))
        assertFalse(daily.current(today, selected, 2L))
        val unrelated = selected.record(setOf("2022-2023-1"))
        assertTrue(daily.current(today, unrelated, 1L))
        for (date in listOf(today, tomorrow)) {
            val keys = setOf(AcademicTerm.current(date).key)
            val returned = selected.record(keys).record(keys, restored = true)
            assertFalse(daily.current(today, returned, 1L))
        }
    }

    @Test fun localCalendarsDoNotDependOnTheSchoolRulesTable() {
        val local = CourseDays(dates = dates, sources = selected)
        assertTrue(local.current(today, selected, 9L))
        assertFalse(local.current(today, selected.record(setOf(AcademicTerm.current(today).key)), 9L))
    }
}
