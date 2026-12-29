package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.adapters.sdju.schedule.SdjuScheduleFormat
import com.sh1roko.sdjupocket.adapters.sdju.schedule.SdjuScheduleSource
import com.sh1roko.sdjupocket.data.local.db.AppDatabase.CourseCacheRow
import com.sh1roko.sdjupocket.data.local.db.SchoolAccountId
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.RuleKind
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleRuleCodec
import com.sh1roko.sdjupocket.data.model.ScheduleRules
import com.sh1roko.sdjupocket.data.model.SchoolScheduleError
import com.sh1roko.sdjupocket.data.repository.ScheduleResponses
import com.sh1roko.sdjupocket.data.repository.asSchedule
import com.sh1roko.sdjupocket.school.SchoolId
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SemesterSwitchTest {
    private val autumn = AcademicTerm(2026, 1)
    private val spring = AcademicTerm(2026, 2)
    private val raw = """
        {
          "2026-09-21":[{"type":1,"weekIndex":2,"context":"示例课程","startTime":"08:10","place":"A"}],
          "2027-01-17":[{"type":0,"weekIndex":18,"teachingWeek":true}],
          "2027-02-01":[{"type":0,"weekIndex":21,"teachingWeek":false}],
          "2027-02-22":[{"type":0,"weekIndex":1,"teachingWeek":true},
                        {"type":1,"weekIndex":1,"context":"示例课程","startTime":"08:10","place":"B"}],
          "2027-07-08":[{"type":1,"weekIndex":20,"context":"期末实践","startTime":"12:30"}],
          "2027-07-18":[{"type":0,"weekIndex":21,"teachingWeek":true}],
          "2027-07-19":[{"type":0,"weekIndex":22,"teachingWeek":false}]
        }
    """.trimIndent()

    @Test fun overlappingResponseKeepsEachTermSeparateIncludingEmptyTeachingWeeks() {
        val first = SdjuScheduleFormat.decode(autumn, raw)
        val second = SdjuScheduleFormat.decode(spring, raw)
        assertEquals(18, first.totalWeeks)
        assertEquals(21, second.totalWeeks)
        assertEquals(LocalDate.of(2026, 9, 14), first.semester.firstMonday)
        assertEquals(LocalDate.of(2027, 2, 22), second.semester.firstMonday)
        assertEquals(1, first.size)
        assertEquals(2, second.size)
        assertTrue(first.entriesOn("2027-02-22").isEmpty())
        assertTrue(second.entriesOn("2026-09-21").isEmpty())
        assertEquals("B", second.weekDays(1).first().cells.first().entry?.place)
        assertEquals("期末实践", second.weekDays(20)[3].cells[2].entry?.name)
        assertEquals(setOf("期末实践", "示例课程"), second.courseNames().toSet())
        assertEquals((2..7).map { YearMonth.of(2027, it) }, teachingMonths(21, second.semester))
        assertEquals(21, YearMonth.of(2027, 7).teachingWeeks(21, second.semester).last)
        assertEquals(LocalDate.of(2027, 7, 18), second.weekDays(21).last().date)
    }

    @Test fun sameNameAndSlotRulesStayInTheChosenTermAfterBackup() {
        val first = SdjuScheduleFormat.decode(autumn, raw)
        val second = SdjuScheduleFormat.decode(spring, raw)
        val a = ScheduleRule.forCourse(first.entriesOn("2026-09-21").single(), RuleKind.Hide, true)
        val b = ScheduleRule.forCourse(second.entriesOn("2027-02-22").single(), RuleKind.Hide, true)
        assertNotEquals(a.id, b.id)
        val custom = ScheduleRule(RuleKind.Add, term = b.term, name = "自习", weekday = 1, slot = 2, weeks = setOf(1))
        val exported = listOf(a, custom).map { ScheduleRuleCodec.decode(ScheduleRuleCodec.encode(it)) }
        val springRules = ScheduleRules(exported, second.semester)
        assertEquals(listOf(custom), springRules.items)
        assertEquals(listOf("示例课程", "自习"), springRules.entriesOn(second, second.semester.firstMonday).map { it.name })
        assertTrue(ScheduleRules(exported, first.semester).entriesOn(first, first.semester.mondayOf(2)).isEmpty())
    }

    @Test fun olderTermsReopenOfflineFromIdenticalPayloadsWithoutSharingRules() = runBlocking {
        val owner = SchoolAccountId(SchoolId.Sdju, 7L)
        val source = SdjuScheduleSource { raw }
        val rows = listOf(autumn, spring).map { term ->
            val document = source.fetch(term)
            CourseCacheRow(owner, document.term.key, 1L, document.payload)
        }

        // Next school year, only the stored keys and payloads survive. Read in menu order.
        val today = LocalDate.of(2027, 9, 14)
        val choices = AcademicTerm.choices(today, rows.map { it.term })
        assertEquals(listOf(AcademicTerm(2027, 2), AcademicTerm(2027, 1), spring, autumn), choices)
        val cache = ScheduleResponses { payload, term -> SdjuScheduleFormat.decode(term, payload) }
        val (second, first) = choices.takeLast(2).map { term ->
            val row = rows.single { it.term == term.key }
            requireNotNull(row.asSchedule(owner, term, cache)).schedule
        }
        val hide = ScheduleRule.forCourse(first.entriesOn("2026-09-21").single(), RuleKind.Hide, true)
        val firstRules = ScheduleRules(listOf(hide), first.semester)
        val secondRules = ScheduleRules(listOf(hide), second.semester)
        assertEquals(0, TeachingMonth(YearMonth.of(2026, 9), first, firstRules).lessonCount)
        assertEquals(1, TeachingMonth(YearMonth.of(2027, 2), second, secondRules).lessonCount)
        val last = TeachingMonth(YearMonth.of(2027, 7), second, secondRules).weeks.last()
        assertEquals(21, last.number)
        assertTrue(last.days.all { it.lessons == 0 })
    }

    @Test fun aDifferentTermOrEmptyResponseCannotReplaceTheCache() {
        assertThrows(SchoolScheduleError::class.java) { SdjuScheduleFormat.decode(AcademicTerm(2027, 1), raw) }
        assertThrows(SchoolScheduleError::class.java) { SdjuScheduleFormat.decode(spring, "{}") }
    }
}
