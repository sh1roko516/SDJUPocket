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
        assertTrue(daily.current(today, selected, 1L, ScheduleRevisions.Empty))
        assertFalse(daily.current(tomorrow, selected, 1L, ScheduleRevisions.Empty))
        assertFalse(daily.current(today, selected, 2L, ScheduleRevisions.Empty))
        val unrelated = selected.record(setOf("2022-2023-1"))
        assertTrue(daily.current(today, unrelated, 1L, ScheduleRevisions.Empty))
        for (date in listOf(today, tomorrow)) {
            val keys = setOf(AcademicTerm.current(date).key)
            val returned = selected.record(keys).record(keys, restored = true)
            assertFalse(daily.current(today, returned, 1L, ScheduleRevisions.Empty))
        }
    }

    @Test fun returningAfterASchoolPublicationCannotReplayThePreviousDocument() {
        val unrelated = ScheduleRevisions.Empty.record(setOf("2022-2023-1"))
        assertTrue(daily.current(today, selected, 1L, unrelated))
        for (date in listOf(today, tomorrow)) {
            val keys = setOf(AcademicTerm.current(date).key)
            val updated = unrelated.record(keys)
            assertFalse(daily.current(today, selected, 1L, updated))
            val fresh = daily.copy(documents = updated)
            assertTrue(fresh.current(today, selected, 1L, updated))
            assertFalse(fresh.current(today, selected, 1L, updated.record(keys)))
        }
    }

    @Test fun localCalendarsDoNotDependOnTheSchoolRulesTable() {
        val local = CourseDays(dates = dates, sources = selected)
        assertTrue(local.current(today, selected, 9L, ScheduleRevisions.Empty))
        assertFalse(local.current(today, selected.record(setOf(AcademicTerm.current(today).key)), 9L, ScheduleRevisions.Empty))
    }
}
