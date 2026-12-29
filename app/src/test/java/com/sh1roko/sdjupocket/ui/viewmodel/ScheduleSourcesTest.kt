package com.sh1roko.sdjupocket.ui.viewmodel

import com.sh1roko.sdjupocket.data.local.RuleConflict
import com.sh1roko.sdjupocket.data.local.ScheduleRuleEdit
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.RuleKind
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.data.model.TermStart
import com.sh1roko.sdjupocket.data.repository.LocalSchedules
import com.sh1roko.sdjupocket.data.repository.LocalSnapshot
import com.sh1roko.sdjupocket.data.repository.LocalTimetable
import com.sh1roko.sdjupocket.data.repository.ScheduleInventory
import com.sh1roko.sdjupocket.data.repository.withRule
import com.sh1roko.sdjupocket.features.schedule.ImportedLesson
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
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
        val added = local.withRule(ScheduleOrigin.MANUAL, ScheduleRuleEdit(null, add))
        val initial = added.manual!!.rules.single()
        val changed = added.withRule(ScheduleOrigin.MANUAL, ScheduleRuleEdit(initial, add.copy(name = "自习二")))
        val preview = ScheduleInventory(10L, changed, null).describe(term)
        assertEquals(1, preview.manualCount)
        assertEquals(1, preview.icsCount)
        assertNull(preview.schoolCount)
        val manual = LocalSnapshot(10L, changed).result!!
        assertEquals("自习二", manual.localRules.single().name)
        assertEquals(10L, manual.sourceRevision)
        assertEquals(0, manual.schedule.size)
        val other = changed.copy(active = ScheduleOrigin.ICS)
        val saved = manual.localRules.single()
        val remove = ScheduleRuleEdit(saved, saved, remove = true)
        assertThrows(IllegalArgumentException::class.java) { other.withRule(ScheduleOrigin.MANUAL, remove) }
        assertThrows(RuleConflict::class.java) {
            changed.withRule(ScheduleOrigin.MANUAL, ScheduleRuleEdit(initial, initial, remove = true))
        }
        val imported = LocalSnapshot(11L, other).result!!
        assertTrue(imported.localRules.isEmpty())
        assertEquals(1, imported.schedule.size)
        assertEquals(local, changed.withRule(ScheduleOrigin.MANUAL, remove))
        assertNull(LocalSnapshot(12L, other.copy(active = ScheduleOrigin.SCHOOL)).result)
    }

    @Test fun anEditorCannotOverwriteAnotherWindowOrRestoreEvenWithAnEqualTimestamp() {
        val original = ScheduleRule(RuleKind.Edit, target = "实验", name = "原名称")
        val draft = original.copy(name = "草稿")
        val newer = original.copy(name = "已修改")
        val edit = ScheduleRuleEdit(original, draft)
        edit.checkCalendar(semester.firstMonday)
        assertThrows(RuleConflict::class.java) { edit.checkCalendar(null) }
        assertThrows(RuleConflict::class.java) { edit.checkCalendar(semester.firstMonday.minusWeeks(1)) }
        assertEquals(draft.name, edit.resolve(original)?.name)
        assertThrows(RuleConflict::class.java) { edit.resolve(null) }
        assertThrows(RuleConflict::class.java) { edit.resolve(newer) }
        assertThrows(RuleConflict::class.java) { ScheduleRuleEdit(null, draft).resolve(newer) }
        assertThrows(RuleConflict::class.java) { ScheduleRuleEdit(original, original, remove = true).resolve(newer) }
        assertThrows(IllegalArgumentException::class.java) { ScheduleRuleEdit(original, add) }
        assertThrows(IllegalArgumentException::class.java) { ScheduleRuleEdit(null, draft, remove = true) }
        assertNull(ScheduleRuleEdit(original, original, remove = true).resolve(original))
    }

    @Test fun defaultDatesStayInRequestedSemesterWithoutASchoolCache() {
        for (number in 1..2) {
            val selected = term.copy(number = number)
            val state = ScheduleInventory(0L, LocalSchedules(), null).describe(selected)
            assertTrue(selected.containsStart(state.suggested.firstMonday))
            assertEquals(18, state.suggested.teachingWeeks)
        }
    }

    @Test fun localSourcesUseTheThirdTermsOpeningAndRespectTheLocalWeekLimit() {
        val school = SchoolCalendar(
            "示例学校", "北校区", ZoneId.of("Asia/Tokyo"), SchoolCalendar.Legacy.slots,
            listOf(TermStart(9, weeks = 32), TermStart(1), TermStart(5, weeks = 8)),
        )
        val inventory = ScheduleInventory(0L, LocalSchedules(), null)
        val summer = inventory.describe(term.copy(number = 3), school)
        assertEquals(Semester(LocalDate.of(2027, 5, 3), 8), summer.suggested)
        assertEquals(30, inventory.describe(term, school).suggested.teachingWeeks)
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
