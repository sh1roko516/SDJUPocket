package com.sh1roko.sdjupocket.data.backup

import com.sh1roko.sdjupocket.adapters.sdju.schedule.SdjuScheduleFormat
import com.sh1roko.sdjupocket.data.local.SchoolTimestamps
import com.sh1roko.sdjupocket.data.local.db.AppDatabase.CourseCacheRow
import com.sh1roko.sdjupocket.data.local.db.SchoolAccountId
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.RuleKind
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.SchedulePayload
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.SchoolScheduleFormat
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.data.repository.LocalSchedules
import com.sh1roko.sdjupocket.data.repository.LocalSchedulesCodec
import com.sh1roko.sdjupocket.data.repository.LocalTimetable
import com.sh1roko.sdjupocket.features.schedule.ImportedLesson
import com.sh1roko.sdjupocket.school.SchoolId
import java.time.LocalTime
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleArchiveTest {
    private val archive = LocalScheduleArchive(SchoolId.Sdju, SdjuScheduleFormat)

    private fun term(week: Int) = CourseBackup("2026-$week", 1L, """{"courses":[{"weekIndex":$week}]}""")

    @Test fun onlyOwnSchoolRowsCanBePreparedForExport() {
        val other = SchoolId("other")
        val lesson = CourseCacheRow(SchoolAccountId(other, 2), "2026-2027-1", 7, "custom")
        val scoped = LocalScheduleArchive(other, SdjuScheduleFormat)
        assertThrows(IllegalArgumentException::class.java) { archive.readCourse(lesson) }
        assertEquals(CourseBackup(lesson.term, 7, "custom"), scoped.readCourse(lesson))
        assertThrows(IllegalArgumentException::class.java) {
            scoped.readCourse(lesson.copy(owner = SchoolAccountId(SchoolId.Sdju, 2)))
        }
    }

    @Test fun mergeChecksIdentityBeforeParsingAndKeepsLocalFormatsOutOfTheSchoolDecoder() {
        val other = SchoolId("other")
        val calls = mutableListOf<Pair<AcademicTerm?, String>>()
        val scoped = LocalScheduleArchive(other, object : SchoolScheduleFormat by SdjuScheduleFormat {
            override fun acceptsBackup(term: AcademicTerm?, payload: String): Boolean {
                calls.add(term to payload)
                return payload == "custom"
            }
        })
        val fall = AcademicTerm(2026, 1)
        val schoolCourse = CourseBackup(fall.key, 1, "custom")
        val local = localCourse()
        val rows = listOf(schoolCourse, local, term(1), schoolCourse.copy(payload = "invalid"))
        fun data(school: SchoolId) =
            AccountBackup("student", "", emptyList(), emptyList(), emptyList(), rows, school = school)
        assertThrows(BackupFailure::class.java) { BackupMerge("student", data(SchoolId.Sdju), scoped) }
        assertThrows(BackupFailure::class.java) { BackupMerge("another", data(other), scoped) }
        assertTrue(calls.isEmpty())

        val plan = BackupMerge("student", data(other), scoped)
        assertEquals(listOf(schoolCourse, local), plan.courses)
        assertEquals(listOf(fall to "custom", fall to "invalid"), calls)
    }

    @Test fun unsupportedSemesterKeysCannotEnterTheLegacyReader() {
        val calls = mutableListOf<String>()
        val permissive = object : SchoolScheduleFormat by SdjuScheduleFormat {
            override fun acceptsBackup(term: AcademicTerm?, payload: String): Boolean {
                calls.add(payload)
                return true
            }
        }
        val old = term(0)
        val unsupported = CourseBackup("2026-2027-3", 1L, "unsupported")
        val legacy = LocalScheduleArchive(SchoolId.Sdju, permissive)
        assertEquals(listOf(old), legacy.preflight(listOf(unsupported, old)))
        assertEquals(listOf(old.payload), calls)
    }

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

    @Test fun orderedSourcesAndTheirRulesSurviveLocalStorageAndEncryptedRestore() {
        val fall = AcademicTerm(2026, 1)
        val old = localCourse()
        val original = LocalSchedulesCodec.decode(fall, old.payload)
        // Previously stored, inactive local tables must not silently become overlays on upgrade.
        assertEquals(listOf(ScheduleOrigin.ICS), original.order)
        val selection = original.copy(
            overlays = listOf(ScheduleOrigin.MANUAL, ScheduleOrigin.TABLE, ScheduleOrigin.SCHOOL),
            table = original.ics!!.copy(rules = original.manual!!.rules),
        )
        val row = old.copy(payload = LocalSchedulesCodec.encode(fall, selection))
        assertEquals(selection, LocalSchedulesCodec.decode(fall, row.payload))

        val backup = AccountBackup(
            "student", "", emptyList(), emptyList(), emptyList(), listOf(archive.forExport(row)), school = archive.school,
        )
        val password = "sample-password".toCharArray()
        val bytes = BackupCodec.encode(backup, password)
        val restored = BackupCodec.decodeForSchool(bytes.inputStream(), password, backup.owner, archive.school)
        val course = BackupMerge(backup.owner, restored, archive).courses.single()
        assertEquals(row.term, course.term)
        assertEquals(selection, LocalSchedulesCodec.decode(fall, course.payload))
    }

    @Test fun futureTableRulesInvalidateTheTermEvenWhenTheTableIsHidden() {
        val fall = AcademicTerm(2026, 1)
        val old = localCourse()
        val base = LocalSchedulesCodec.decode(fall, old.payload)
        val future = base.manual!!.rules.single().copy(updatedAt = Long.MAX_VALUE)
        val bad = base.copy(table = base.ics!!.copy(rules = listOf(future)))
        val newer = old.copy(fetchedAt = old.fetchedAt + 1, payload = LocalSchedulesCodec.encode(fall, bad))
        assertEquals(listOf(old.fetchedAt), archive.preflight(listOf(old, newer)).map { it.fetchedAt })
    }

    @Test fun duplicateAndMissingLocalSourcesCannotReplaceAnOlderValidSelection() {
        val fall = AcademicTerm(2026, 1)
        val old = localCourse()
        val base = LocalSchedulesCodec.decode(fall, old.payload)
        val invalid = listOf(
            base.copy(overlays = listOf(ScheduleOrigin.ICS)),
            base.copy(overlays = listOf(ScheduleOrigin.MANUAL, ScheduleOrigin.MANUAL)),
            base.copy(manual = null, overlays = listOf(ScheduleOrigin.MANUAL)),
            base.copy(active = ScheduleOrigin.SCHOOL, ics = null, overlays = listOf(ScheduleOrigin.ICS)),
        )
        val newer = invalid.mapIndexed { index, data ->
            assertThrows(IllegalArgumentException::class.java) { LocalSchedulesCodec.encode(fall, data) }
            val raw = JSONObject(old.payload).apply {
                put("active", data.active.name)
                put("overlays", data.overlays.joinToString(",") { it.name })
                if (data.manual == null) remove("manual")
                if (data.ics == null) remove("ics")
            }.toString()
            assertThrows(IllegalArgumentException::class.java) { LocalSchedulesCodec.decode(fall, raw) }
            old.copy(fetchedAt = old.fetchedAt + index + 1, payload = raw)
        }
        assertEquals(listOf(old), archive.preflight(newer + old))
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
        assertEquals(now, SchoolTimestamps.next(Long.MAX_VALUE, now))
        assertEquals(now, SchoolTimestamps.next(now - 1, now))
        assertEquals(now + 1, SchoolTimestamps.next(now, now))
        assertEquals(now + 61_001, SchoolTimestamps.next(now + 61_000, now))
    }

    @Test fun anOversizedLegacyRowExportsWithoutChangingAnyLessonsOrShorteningTheSemester() {
        val term = AcademicTerm(2026, 1)
        val schedule = """{"2026-09-14":[
            {"type":1,"weekIndex":1,"context":" A ","place":"南楼","startTime":"8:10","endTime":"11:30"},
            {"type":1,"weekIndex":1,"context":"B","place":"C208","startTime":"12:30"}],
            "2026-09-21":[{"type":0,"weekIndex":2}],"extra":"${"x".repeat(SchedulePayload.MAX_BYTES)}"}"""
        val original = CourseBackup(term.key, 5L, schedule)
        val reduced = archive.forExport(original)
        assertTrue(reduced.compacted)
        assertTrue(SchedulePayload.fits(reduced.payload))
        val a = SdjuScheduleFormat.decode(term, schedule)
        val b = SdjuScheduleFormat.decode(term, reduced.payload)
        assertEquals(a.semester, b.semester)
        assertEquals(a.entriesOn("2026-09-14"), b.entriesOn("2026-09-14"))
        assertEquals(reduced, archive.forExport(reduced))
        assertEquals(listOf(reduced), archive.preflight(listOf(reduced)))
        assertThrows(BackupFailure::class.java) {
            archive.forExport(original.copy(term = "opaque"))
        }
        assertTrue(original.payload.length > SchedulePayload.MAX_BYTES)
    }

    @Test fun localRevisionsAndInactiveRulesCannotIntroduceFarFutureTimestamps() {
        val valid = localCourse().copy(fetchedAt = System.currentTimeMillis() + 60_000L)
        val candidates = listOf(
            valid, valid.copy(fetchedAt = 0L), valid.copy(fetchedAt = Long.MAX_VALUE), localCourse(Long.MAX_VALUE),
        )
        assertEquals(listOf(valid), archive.preflight(candidates))
    }
}
