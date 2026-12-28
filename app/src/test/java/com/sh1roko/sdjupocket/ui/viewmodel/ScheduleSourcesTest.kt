package com.sh1roko.sdjupocket.ui.viewmodel

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.RuleKind
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.data.repository.LocalSchedules
import com.sh1roko.sdjupocket.data.repository.LocalSnapshot
import com.sh1roko.sdjupocket.data.repository.LocalTimetable
import com.sh1roko.sdjupocket.data.repository.ScheduleInventory
import com.sh1roko.sdjupocket.data.repository.withRule
import com.sh1roko.sdjupocket.features.schedule.ImportedLesson
import java.time.LocalTime
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class ScheduleSourcesTest {
    private val term = AcademicTerm(2026, 1)
    private val semester = Semester.Legacy
    private val add = ScheduleRule(RuleKind.Add, weekday = 1, slot = 1, weeks = setOf(1), name = "自习")
    private val lesson = ImportedLesson(semester.firstMonday, "实验", "", LocalTime.of(16, 10), LocalTime.of(16, 55))
    private val local = LocalSchedules(
        ScheduleOrigin.MANUAL, LocalTimetable(semester), LocalTimetable(semester, listOf(lesson)),
    )

    @Test fun sameMondayKeepsManualAndImportedRulesSeparate() {
        val added = local.withRule(ScheduleOrigin.MANUAL, add, false)
        val changed = added.withRule(ScheduleOrigin.MANUAL, add.copy(name = "自习二"), false)
        val preview = ScheduleInventory(10L, changed, null).describe(term)
        assertEquals(1, preview.manualCount)
        assertEquals(1, preview.icsCount)
        assertNull(preview.schoolCount)
        val manual = LocalSnapshot(term, 1L, 10L, changed).result!!
        assertEquals("自习二", manual.localRules.single().name)
        assertEquals(10L, manual.sourceRevision)
        assertEquals(0, manual.schedule.size)
        val other = changed.copy(active = ScheduleOrigin.ICS)
        assertThrows(IllegalArgumentException::class.java) { other.withRule(ScheduleOrigin.MANUAL, add, true) }
        val imported = LocalSnapshot(term, 2L, 11L, other).result!!
        assertTrue(imported.localRules.isEmpty())
        assertEquals(1, imported.schedule.size)
        assertEquals(local, changed.withRule(ScheduleOrigin.MANUAL, add, true))
        assertNull(LocalSnapshot(term, 3L, 12L, other.copy(active = ScheduleOrigin.SCHOOL)).result)
    }

    @Test fun defaultDatesStayInRequestedSemesterWithoutASchoolCache() {
        for (number in 1..2) {
            val selected = term.copy(number = number)
            val state = ScheduleInventory(0L, LocalSchedules(), null).describe(selected)
            assertTrue(selected.containsStart(state.suggested.firstMonday))
            assertEquals(18, state.suggested.teachingWeeks)
        }
    }

    @Test fun calendarReadIsStrictBoundedAndStripsBom() {
        assertEquals("BEGIN", readCalendarFile { "\uFEFFBEGIN".byteInputStream() })
        assertThrows(IllegalArgumentException::class.java) { readCalendarFile { byteArrayOf(-1).inputStream() } }
        val tooLarge = ByteArray(1024 * 1024 + 32).inputStream()
        assertThrows(IllegalArgumentException::class.java) { readCalendarFile { tooLarge } }
        assertEquals(31, tooLarge.available())
    }

    @Test fun providerFailuresDoNotExposeUrisOrSwallowCancellation() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            readCalendarFile { throw IllegalArgumentException("content://secret") }
        }
        assertFalse(error.message!!.contains("secret"))
        assertThrows(CancellationException::class.java) { readCalendarFile { throw CancellationException() } }
    }
}
