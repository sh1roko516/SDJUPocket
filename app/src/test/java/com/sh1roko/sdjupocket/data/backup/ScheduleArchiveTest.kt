package com.sh1roko.sdjupocket.data.backup

import com.sh1roko.sdjupocket.data.local.ScheduleTimestamps
import com.sh1roko.sdjupocket.adapters.sdju.schedule.SdjuScheduleFormat
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.RuleKind
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.data.repository.LocalSchedules
import com.sh1roko.sdjupocket.data.repository.LocalSchedulesCodec
import com.sh1roko.sdjupocket.data.repository.LocalTimetable
import com.sh1roko.sdjupocket.features.schedule.ImportedLesson
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleArchiveTest {
    private val archive = LocalScheduleArchive(SdjuScheduleFormat)

    private fun term(week: Int) = CourseBackup("2026-$week", 1L, """{"courses":[{"weekIndex":$week}]}""")

    @Test fun unreadableNewerTermCannotDisplaceAnExistingCalendar() {
        val valid = CourseBackup("2026-2027-1", 1, """{"2026-09-07":[{"type":0,"weekIndex":1}]}""")
        val bad = valid.copy(fetchedAt = 2, payload =
            """{"2026-09-07":[{"weekIndex":1,"context":"测试","startTime":"25:20"}]}""")
        val wrongTerm = valid.copy(term = "2026-2027-2")
        val legacy = term(0)
        assertEquals(listOf(valid, legacy), archive.preflight(listOf(valid, bad, wrongTerm, legacy)))
        assertTrue(RestoreReport(MergeResult(1, 0, 2, 2)).message.contains("已跳过 2 份"))
    }

    @Test fun checksAllTermsBeforeMergeAndKeepsLegacyWeekBounds() {
        archive.preflight(listOf(term(0), term(60)))
        for (week in listOf(-1, 61)) {
            assertThrows(IllegalArgumentException::class.java) {
                archive.preflight(listOf(term(1), term(week)))
            }
        }
    }

    private fun localCourse(ruleTime: Long = 1L): CourseBackup {
        val fall = AcademicTerm(2026, 1)
        val rule = ScheduleRule(
            RuleKind.Add, name = "自习", weekday = 1, slot = 1, weeks = setOf(1), updatedAt = ruleTime,
        )
        val lesson = ImportedLesson(
            Semester.Legacy.firstMonday, "实验", "A", LocalTime.of(9, 15), LocalTime.of(9, 55),
        )
        val data = LocalSchedules(
            ScheduleOrigin.ICS,
            manual = LocalTimetable(Semester.Legacy, rules = listOf(rule)),
            ics = LocalTimetable(Semester.Legacy, listOf(lesson)),
        )
        return CourseBackup(LocalSchedulesCodec.key(fall), 2L, LocalSchedulesCodec.encode(fall, data))
    }

    @Test fun normalizesLocalRecordsAndSkipsOnlyMalformedCopiesBeforeMerge() {
        val valid = localCourse()
        val newer = valid.copy(fetchedAt = 3L)
        val legacy = term(1)
        val candidates = listOf(
            valid.copy(payload = "  " + valid.payload + "\n"),
            newer.copy(payload = "{"),
            newer.copy(payload = newer.payload.replace("09:15", "10:15")),
            newer.copy(term = LocalSchedulesCodec.key(AcademicTerm(2026, 2))),
            newer.copy(term = LocalSchedulesCodec.PREFIX + "invalid"),
            legacy,
        )
        assertEquals(listOf(valid, legacy), archive.preflight(candidates))
    }

    @Test fun futureSchoolDataCannotMaskTheLocalSemesterOrRuleForever() {
        val valid = CourseBackup("2026-2027-1", 1, """{"2026-09-07":[{"type":0,"weekIndex":1}]}""")
        val rule = ScheduleRule(RuleKind.Hide, target = "A", updatedAt = 1L)
        assertEquals(listOf(valid), archive.preflight(listOf(valid, valid.copy(fetchedAt = Long.MAX_VALUE))))
        assertEquals(listOf(rule), archive.preflightRules(listOf(rule, rule.copy(updatedAt = Long.MAX_VALUE))))
        val report = RestoreReport(MergeResult(0, 0, 1, invalidRuleTimes = 1))
        assertTrue(report.message.contains("已跳过 1 条时间异常的课表规则"))
    }

    @Test fun legacyBadRevisionsCanBeReplacedWithoutBreakingNormalOrdering() {
        val now = 2_000_000L
        assertEquals(now, ScheduleTimestamps.next(Long.MAX_VALUE, now))
        assertEquals(now, ScheduleTimestamps.next(now - 1, now))
        assertEquals(now + 1, ScheduleTimestamps.next(now, now))
        assertEquals(now + 61_001, ScheduleTimestamps.next(now + 61_000, now))
    }

    @Test fun localRevisionsAndInactiveRulesCannotIntroduceFarFutureTimestamps() {
        val valid = localCourse().copy(fetchedAt = System.currentTimeMillis() + 60_000L)
        val candidates = listOf(
            valid, valid.copy(fetchedAt = 0L), valid.copy(fetchedAt = Long.MAX_VALUE), localCourse(Long.MAX_VALUE),
        )
        assertEquals(listOf(valid), archive.preflight(candidates))
    }
}
