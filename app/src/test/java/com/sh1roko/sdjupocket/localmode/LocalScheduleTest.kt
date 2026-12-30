package com.sh1roko.sdjupocket.localmode

import com.sh1roko.sdjupocket.data.model.RuleKind
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.features.schedule.ImportedLesson
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalScheduleTest {
    private val term = Semester(LocalDate.of(2026, 12, 28), 18)
    private val seminar = ScheduleRule(
        RuleKind.Add, weekday = 1, slot = 1, span = 2, weeks = setOf(1, 3, 5),
        name = "研讨课", teacher = "老师", place = "A 楼", note = "小组发言", term = term.firstMonday.toString(),
    )
    private val calendar = ImportedLesson(
        term.mondayOf(3), "早读", "图书馆", LocalTime.of(7, 25), LocalTime.of(7, 55),
    )
    private val data = LocalSchedule(term).replace(seminar).withCalendar(listOf(calendar))

    @Test fun startsEmptyAndKeepsManualAndCalendarCoursesAcrossRestarts() {
        var disk: String? = null
        fun open() = LocalScheduleStore({ disk }, { disk = it }).also { it.load() }
        val store = open()
        val empty = requireNotNull(store.state.value)
        assertNull(empty.semester)
        assertNull(disk)
        store.save(empty, data)
        val restored = requireNotNull(open().state.value)
        assertEquals(term, restored.semester)
        assertEquals(listOf(seminar), restored.courses)
        val day = restored.entries(term.mondayOf(3))
        assertEquals(listOf("早读", "研讨课"), day.map { it.name })
        assertEquals("07:25", day.first().startTime)
        assertEquals(seminar.customId, day.last().customId)
        assertEquals("小组发言", day.last().note)
        assertTrue(restored.entries(term.mondayOf(2)).isEmpty())
        assertTrue(restored.entries(term.mondayOf(19)).isEmpty())
        assertTrue(restored.replace(seminar.copy(enabled = false)).entries(term.mondayOf(1)).isEmpty())
        assertEquals("补课", restored.replace(seminar.copy(name = "补课")).entries(term.mondayOf(5)).single().name)
        assertEquals("早读", restored.remove(seminar.customId).entries(term.mondayOf(3)).single().name)
        assertEquals("研讨课", restored.withCalendar(emptyList()).entries(term.mondayOf(3)).single().name)
    }

    @Test fun newMondayMovesManualRulesAndKeepsAbsoluteCalendarDates() {
        val newTerm = Semester(term.mondayOf(2), 16)
        val moved = LocalSchedule.decode(data.moveTo(newTerm).encode())
        assertEquals(seminar.customId, moved.courses.single().customId)
        assertEquals("研讨课", moved.entries(newTerm.firstMonday).single().name)
        assertEquals("早读", moved.entries(calendar.date).single().name)
        assertFalse(data.canUse(term.copy(teachingWeeks = 4)))
        assertFalse(data.canUse(term.copy(firstMonday = term.mondayOf(4))))
        assertFalse(data.canUse(term.copy(teachingWeeks = 31)))
        assertThrows(IllegalArgumentException::class.java) { data.moveTo(term.copy(teachingWeeks = 3)) }
    }

    @Test fun disabledTableSurvivesCalendarAndManualChangesAndRestoresWithoutDuplicates() {
        val table = listOf(calendar, calendar.copy(name = "表格课程", date = term.mondayOf(8)))
        val imported = data.importTable(table)
        val shown = LocalSchedule.decode(imported.encode())
        assertEquals("ICS、表格", shown.fileSource(shown.entries(calendar.date).first()))
        assertEquals(2, shown.entries(calendar.date).size)
        assertEquals("表格", shown.fileSource(shown.entries(term.mondayOf(8)).single()))
        val hidden = shown.showTable(false).remove(seminar.customId).withCalendar(emptyList())
        val loaded = LocalSchedule.decode(hidden.encode())
        assertFalse(loaded.tableEnabled)
        assertEquals(table, loaded.table)
        assertTrue(loaded.entries(calendar.date).isEmpty())
        assertFalse(loaded.canUse(term.copy(teachingWeeks = 7)))
        assertThrows(IllegalArgumentException::class.java) { loaded.importTable(table) }
        val visible = loaded.moveTo(term.copy(teachingWeeks = 8)).showTable(true)
        assertEquals("表格", visible.fileSource(visible.entries(calendar.date).single()))
        assertTrue(visible.removeTable().entries(calendar.date).isEmpty())
    }

    @Test fun noSchoolLayerOrUnusedRuleTypesCanBeSmuggledThroughTheSharedCodec() {
        val raw = data.encode()
        for (changed in listOf(
            JSONObject(raw).put("active", "SCHOOL"),
            JSONObject(raw).put("overlays", "ICS,SCHOOL"),
            JSONObject(raw).put("term", "2027-2028-1"),
        )) {
            assertThrows(IllegalArgumentException::class.java) { LocalSchedule.decode(changed.toString()) }
        }
        val hidden = ScheduleRule(RuleKind.Hide, target = "早读", term = term.firstMonday.toString())
        assertThrows(IllegalArgumentException::class.java) { LocalSchedule(term, listOf(hidden)).encode() }
    }

    @Test fun staleEditorsWriteFailuresAndCorruptDocumentsCannotReplaceTheLastGoodState() {
        var disk = "broken"
        var full = false
        val store = LocalScheduleStore({ disk }, { if (full) throw IOException() else disk = it })
        store.load()
        val unreadable = requireNotNull(store.state.value)
        assertNotNull(unreadable.error)
        assertThrows(IllegalStateException::class.java) { store.save(unreadable, data) }
        assertEquals("broken", disk)
        disk = data.encode()
        store.load()
        val old = requireNotNull(store.state.value)
        assertNull(old.error)
        full = true
        assertThrows(IOException::class.java) { store.save(old, LocalSchedule(term)) }
        assertSame(old, store.state.value)
        full = false
        store.save(old, LocalSchedule(term))
        assertThrows(IllegalStateException::class.java) { store.save(old, data) }
        assertTrue(LocalSchedule.decode(disk).courses.isEmpty())
    }
}
