package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.JwglException
import com.sh1roko.sdjupocket.data.model.RuleKind
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleRuleCodec
import com.sh1roko.sdjupocket.data.model.ScheduleRules
import com.sh1roko.sdjupocket.data.remote.jwgl.ScheduleParser
import java.time.LocalDate
import java.time.YearMonth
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

    @Test fun menuOrdersCachedTermsNewestFirstAndKeepsBothCurrentTerms() {
        val older = AcademicTerm(2024, 2)
        val previous = AcademicTerm(2025, 1)
        assertEquals(
            listOf(spring, autumn, previous, older),
            AcademicTerm.choices(autumn, listOf(
                older.key, previous.key, autumn.key, previous.key, "2025-2030-2", "broken", "2025-2026-3",
            )),
        )
        assertEquals(listOf(spring, autumn), AcademicTerm.choices(spring, emptyList()))
        assertEquals("2026-2027学年第2学期", spring.fullLabel)
    }

    @Test fun selectionRestoresLegacyNumbersAndFullYearKeys() {
        val earlier = AcademicTerm(2025, 2)
        assertEquals(spring, AcademicTerm.restore(autumn, "2"))
        assertEquals(earlier, AcademicTerm.restore(autumn, earlier.key))
        assertEquals(autumn, AcademicTerm.restore(autumn, ""))
        assertEquals(autumn, AcademicTerm.restore(autumn, "2027-2028-2"))
    }

    @Test fun monthAndCacheKeyFollowTheSchoolYearAcrossJanuary() {
        assertEquals(autumn, AcademicTerm.current(LocalDate.of(2027, 1, 2)))
        assertEquals(spring, AcademicTerm.current(LocalDate.of(2027, 2, 22)))
        assertEquals(YearMonth.of(2026, 11), autumn.queryMonth)
        assertEquals(YearMonth.of(2027, 5), spring.queryMonth)
        assertEquals("2026-2027-1", autumn.key)
        assertEquals("2026-2027-2", spring.key)
        assertEquals("2027-2028-1", AcademicTerm.current(LocalDate.of(2027, 9, 1)).key)
    }

    @Test fun overlappingResponseKeepsEachTermSeparateIncludingEmptyTeachingWeeks() {
        val first = ScheduleParser.parse(raw, autumn)
        val second = ScheduleParser.parse(raw, spring)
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
        val first = ScheduleParser.parse(raw, autumn)
        val second = ScheduleParser.parse(raw, spring)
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

    @Test fun aDifferentTermOrEmptyResponseCannotReplaceTheCache() {
        assertThrows(JwglException::class.java) { ScheduleParser.parse(raw, AcademicTerm(2027, 1)) }
        assertThrows(JwglException::class.java) { ScheduleParser.parse("{}", spring) }
    }
}
