package com.sh1roko.sdjupocket.data.backup

import com.sh1roko.sdjupocket.adapters.sdju.schedule.SdjuScheduleFormat
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.RuleKind
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleRuleCodec
import com.sh1roko.sdjupocket.data.model.ScheduleRules
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.ui.screen.TeachingMonth
import com.sh1roko.sdjupocket.ui.screen.rangeText
import com.sh1roko.sdjupocket.ui.screen.weekDays
import com.sh1roko.sdjupocket.widget.WidgetAgenda
import java.time.LocalDate
import java.time.YearMonth
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ScheduleContractIntegrationTest {
    private val owner = "synthetic-schedule"
    private val password = "fixture-only".toCharArray()

    // Captured from the single-module writer at 5bc15f4, using synthetic data only.
    @Test fun existingV6BackupProjectsTheSameLessonsAcrossAppConsumers() {
        val payload = requireNotNull(javaClass.getResourceAsStream("/schedule-v6.b64"))
            .use { Base64.getMimeDecoder().decode(it.readBytes()) }
        assertEquals(6, payload[7].toInt())
        assertThrows(BackupFailure::class.java) {
            BackupCodec.decode(payload.inputStream(), password, "different-account")
        }
        val data = BackupCodec.decode(payload.inputStream(), password, owner)
        val course = LocalScheduleArchive(SchoolId.Sdju, SdjuScheduleFormat).preflight(data.courses).single()
        assertEquals("2026-2027-1", course.term)
        val index = SdjuScheduleFormat.decode(AcademicTerm(2026, 1), course.payload)
        val sunday = LocalDate.of(2026, 9, 20)
        val raw = index.entriesOn(sunday.toString()).single()
        val rules = ScheduleRules(data.rules, index.semester)
        val edited = rules.entriesOn(index, sunday)
        assertEquals(listOf("制图", "自习"), edited.map { it.name })
        assertEquals("示例", edited.first().teacher)
        assertEquals("C", edited.first().place)
        assertEquals("补课", raw.name)
        assertEquals("A", raw.place)
        assertEquals("本学期全部同名课程", data.rules.first().rangeText())
        assertEquals(data.rules[1].id, ScheduleRule.forCourse(edited.first(), RuleKind.Edit, whole = false).id)

        val grid = index.weekDays(1, rules).last()
        assertEquals(edited, grid.cells.flatMap { it.entries })
        assertEquals(2, grid.cells.first().span)
        val month = TeachingMonth(YearMonth.from(sunday), index, rules)
        assertEquals(4, month.lessonCount)
        assertEquals(edited.size, month.weeks.first().days.last().lessons)
        val widget = WidgetAgenda.from(index, rules, sunday.atTime(8, 15))
        assertEquals(edited, widget.today)
        assertEquals("B", widget.tomorrow?.place)
        assertEquals("制图", widget.tomorrow?.name)
        assertEquals(raw, index.entriesOn(sunday.toString()).single())

        val saved = BackupCodec.encode(data, password)
        val restored = BackupCodec.decode(saved.inputStream(), password, owner)
        assertEquals(data.courses, restored.courses)
        assertEquals(data.rules, restored.rules)
        assertEquals(edited, ScheduleRules(restored.rules, index.semester).entriesOn(index, sunday))
    }

    @Test fun editorAndDatabaseRejectInvalidRulesAndTrailingBytes() {
        val add = ScheduleRule(RuleKind.Add, weekday = 1, slot = 1, name = "自习", weeks = setOf(1))
        assertThrows(IllegalArgumentException::class.java) { ScheduleRuleCodec.encode(add.copy(slot = 6)) }
        val late = add.copy(slot = 16)
        val scoped = ScheduleRuleCodec.encode(late, 16)
        assertEquals(late, ScheduleRuleCodec.decode(scoped, 16))
        assertThrows(IllegalArgumentException::class.java) { ScheduleRuleCodec.decode(scoped) }
        assertThrows(IllegalArgumentException::class.java) { ScheduleRuleCodec.encode(late.copy(slot = 17), 17) }
        val bytes = ScheduleRuleCodec.encode(add)
        assertEquals(add, ScheduleRuleCodec.decode(bytes))
        assertThrows(IllegalArgumentException::class.java) { ScheduleRuleCodec.decode(bytes + byteArrayOf(0)) }
    }
}
