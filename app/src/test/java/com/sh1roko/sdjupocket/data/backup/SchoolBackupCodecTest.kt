package com.sh1roko.sdjupocket.data.backup

import com.sh1roko.sdjupocket.adapters.sdju.schedule.SdjuScheduleFormat
import com.sh1roko.sdjupocket.automation.ReminderSettings
import com.sh1roko.sdjupocket.contracts.academic.Credits
import com.sh1roko.sdjupocket.contracts.academic.Exam
import com.sh1roko.sdjupocket.contracts.academic.ExamGroup
import com.sh1roko.sdjupocket.contracts.academic.Grade
import com.sh1roko.sdjupocket.contracts.academic.GradeTerm
import com.sh1roko.sdjupocket.contracts.academic.TrainingPlan
import com.sh1roko.sdjupocket.data.local.StudyCredentials
import com.sh1roko.sdjupocket.data.local.UserSettings
import com.sh1roko.sdjupocket.data.local.db.AcademicRow
import com.sh1roko.sdjupocket.data.mapping.AcademicSection
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.RuleKind
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.data.model.TermStart
import com.sh1roko.sdjupocket.data.repository.LocalSchedules
import com.sh1roko.sdjupocket.data.repository.LocalSchedulesCodec
import com.sh1roko.sdjupocket.data.repository.LocalTimetable
import com.sh1roko.sdjupocket.features.schedule.ImportedLesson
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.workspace.WorkspaceState
import java.io.ByteArrayOutputStream
import java.time.LocalTime
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SchoolBackupCodecTest {
    @get:Rule val temp = TemporaryFolder()

    private val password = "sample-password".toCharArray()
    private val owner = "sample-student"
    private val school = SchoolId("second-school.example")
    private val term = AcademicTerm(2026, 1)
    private val course = CourseBackup(term.key, 1, "synthetic school response")
    private val rule = ScheduleRule(RuleKind.Hide, "实验课")

    private fun sample(
        school: SchoolId = this.school,
        rules: List<ScheduleRule> = emptyList(),
        courses: List<CourseBackup> = listOf(course),
        academic: List<AcademicRow> = emptyList(),
        omitted: Int = 0,
    ) = AccountBackup(
        owner, "", emptyList(), emptyList(), emptyList(), courses, rules = rules, school = school,
        academic = academic, omittedGradeTerms = omitted,
    )

    @Test fun scopedBackupPreservesSourceChoiceLocalTablesAndIndependentRules() {
        val semester = Semester.Legacy
        val lesson = ImportedLesson(semester.firstMonday, rule.target, "实验室", LocalTime.of(9, 0), LocalTime.of(10, 0))
        val local = LocalSchedules(
            ScheduleOrigin.ICS,
            manual = LocalTimetable(semester, rules = listOf(rule.copy(enabled = false))),
            ics = LocalTimetable(semester, listOf(lesson)),
        )
        val row = CourseBackup(LocalSchedulesCodec.key(term), 2, LocalSchedulesCodec.encode(term, local))
        val data = sample(rules = listOf(rule), courses = listOf(course, row))
        val bytes = BackupCodec.encode(data, password)
        assertEquals(13, bytes[7].toInt())
        assertFalse(bytes.decodeToString().contains(school.value))
        val restored = BackupCodec.decodeForSchool(bytes.inputStream(), password, owner, school)
        restored.checkOwner(owner, school)
        restored.checkContents()
        assertEquals(school, restored.school)
        assertEquals(data.courses, restored.courses)
        assertEquals(data.rules, restored.rules)
        assertEquals(local, LocalSchedulesCodec.decode(term, restored.courses.last().payload))
    }

    @Test fun scopedRulesRoundTripAndAreCheckedAgainAgainstTheReceivingCalendar() {
        val calendar = SchoolCalendar(
            "测试学校", "东区", SchoolCalendar.Legacy.zone,
            SchoolCalendar.Legacy.slots + ("19:30" to "20:15"),
            listOf(TermStart(9), TermStart(1), TermStart(5)),
        )
        val summer = AcademicTerm(2026, 3)
        val semester = calendar.suggested(summer)
        val late = ScheduleRule(
            RuleKind.Add, term = semester.firstMonday.toString(), weekday = 7, slot = 6,
            weeks = setOf(1), name = "自习", updatedAt = 1L,
        )
        val local = LocalSchedules(ScheduleOrigin.MANUAL, manual = LocalTimetable(semester, rules = listOf(late)))
        val row = CourseBackup(LocalSchedulesCodec.key(summer), 2L, LocalSchedulesCodec.encode(summer, local, calendar))
        val data = sample(rules = listOf(late), courses = listOf(row))
        val bytes = BackupCodec.encode(data, password)
        val decoded = BackupCodec.decodeForSchool(bytes.inputStream(), password, owner, school)
        val plan = BackupMerge(owner, decoded, LocalScheduleArchive(school, SdjuScheduleFormat, calendar))
        assertEquals(listOf(late), plan.rules)
        assertEquals(listOf(row), plan.courses)
        assertThrows(BackupFailure::class.java) {
            BackupMerge(owner, decoded, LocalScheduleArchive(school, SdjuScheduleFormat))
        }
        assertThrows(BackupFailure::class.java) {
            BackupCodec.encode(sample(SchoolId.Sdju, rules = listOf(late)), password)
        }
        assertThrows(BackupFailure::class.java) {
            BackupCodec.encode(sample(rules = listOf(late.copy(slot = 16, span = 2))), password)
        }
    }

    @Test fun sameStudentAtDifferentSchoolsCannotRestoreEachOthersCourses() {
        val data = sample()
        val bytes = BackupCodec.encode(data, password)
        assertEquals(13, bytes[7].toInt())
        assertThrows(BackupFailure::class.java) { data.checkOwner(owner) }
        assertThrows(BackupFailure::class.java) { BackupCodec.decode(bytes.inputStream(), password, owner) }
        assertThrows(BackupFailure::class.java) {
            BackupCodec.decodeForSchool(bytes.inputStream(), password, owner, SchoolId("third-school"))
        }
        assertThrows(BackupFailure::class.java) {
            BackupCodec.decodeForSchool(bytes.inputStream(), password, "another-student", school)
        }
    }

    @Test fun originalSchoolKeepsItsMinimalVersionsAndImplicitIdentity() {
        val old = BackupCodec.encode(sample(SchoolId.Sdju), password)
        assertEquals(4, old[7].toInt())
        val restored = BackupCodec.decodeForSchool(old.inputStream(), password, owner, SchoolId.Sdju)
        assertEquals(SchoolId.Sdju, restored.school)
        assertEquals(listOf(course), restored.courses)
        assertThrows(BackupFailure::class.java) { restored.checkOwner(owner, school) }
        assertThrows(BackupFailure::class.java) {
            BackupCodec.decodeForSchool(old.inputStream(), password, owner, school)
        }
    }

    @Test fun schoolMismatchIsRejectedBeforeReadingOrStagingAnyAttachment() {
        val images = WallpaperFiles(temp.newFile().apply { writeText("sample image") }, null, null)
        val result = ByteArrayOutputStream()
        BackupCodec.write(sample(SchoolId.Sdju, listOf(rule)), password, images, {}) { result }
        val bytes = result.toByteArray()
        assertEquals(6, bytes[7].toInt())
        val input = bytes.inputStream()
        val directory = temp.newFolder()
        assertThrows(BackupFailure::class.java) {
            BackupCodec.decodeForSchool(input, password, owner, school, directory) { error("unexpected wallpaper") }
        }
        assertTrue(input.available() > 0)
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    @Test fun scopedWriterAndDirectMergeRejectUnrelatedDomainsBeforeAccessingFiles() {
        val courses = listOf(course)
        val rows = AcademicSection.Exams.encode(emptyList(), 1)
        for (invalid in listOf(
            AccountBackup(owner, "", emptyList(), emptyList(), listOf(BalanceSnapshot("2026-09-14", 2.0)), courses,
                school = school, academic = rows),
            AccountBackup(owner, "", emptyList(), emptyList(), emptyList(), courses, school = school,
                study = StudyCredentials("sample", "demo"), academic = rows),
            AccountBackup(owner, "", emptyList(), emptyList(), emptyList(), courses, school = school, legacyStudy = true),
            AccountBackup(owner, "999901", emptyList(), emptyList(), emptyList(), courses, school = school, academic = rows),
            AccountBackup(owner, "", emptyList(), emptyList(), emptyList(), courses, school = school,
                appearance = UserSettings(), workspace = WorkspaceState.migrate(), reminders = ReminderSettings(), academic = rows),
        )) {
            assertThrows(BackupFailure::class.java) { invalid.checkContents() }
            assertThrows(BackupFailure::class.java) {
                BackupCodec.write(invalid, password, null, {}) { error("unexpected document write") }
            }
        }
        val files = WallpaperFiles(temp.root.resolve("missing"), null, null)
        for (data in listOf(sample(), sample(academic = rows))) {
            assertThrows(BackupFailure::class.java) {
                BackupCodec.write(data, password, files, {}) { error("unexpected document write") }
            }
        }
    }

    @Test fun mixedAcademicRecordsUseV14WhileSdjuKeepsV6() {
        val exam = Exam("示例考试", "期末", "上午", "教学楼", mapOf("座位" to "01"))
        val grade = Grade("实验课", "优", true, "3", "4", emptyMap())
        val plan = TrainingPlan("示例培养方案", Credits("4", "3", "0", "1", emptyMap()), emptyList())
        val rows = AcademicSection.Exams.encode(listOf(ExamGroup(false, listOf(exam), emptyList())), 10) +
            AcademicSection.Grades.encode(listOf(GradeTerm("秋季", listOf(grade), "17")), 20) +
            AcademicSection.Plan.encode(plan, 30)
        for ((id, version) in listOf(school to 14, SchoolId.Sdju to 6)) {
            val data = sample(id, rules = listOf(rule), academic = rows)
            val bytes = BackupCodec.encode(data, password)
            assertEquals(version, bytes[7].toInt())
            val restored = BackupCodec.decodeForSchool(bytes.inputStream(), password, owner, id)
            assertEquals(data.courses, restored.courses)
            assertEquals(data.rules, restored.rules)
            assertEquals(rows.size, restored.academic.size)
            for ((before, after) in rows.zip(restored.academic)) {
                assertEquals(before.key, after.key)
                assertEquals(before.fetchedAt, after.fetchedAt)
                assertArrayEquals(before.payload, after.payload)
            }
        }
    }

    @Test fun futureGradeRowsCannotBlockLaterRestoresOrPartiallyMergeTheIndex() {
        val rows = AcademicSection.Grades.encode(listOf(GradeTerm("秋", emptyList(), "17")), 20)
        val future = AcademicRow(rows.last().key, Long.MAX_VALUE, rows.last().payload)
        for (id in listOf(school, SchoolId.Sdju)) {
            val archive = LocalScheduleArchive(id, SdjuScheduleFormat)
            val original = sample(id, courses = emptyList(), academic = listOf(rows.first(), future))
            // An older installation could write this archive. It must not merge any part of it.
            assertThrows(BackupFailure::class.java) { BackupMerge(owner, original, archive) }
            val failure = assertThrows(BackupFailure::class.java) {
                BackupCodec.write(original, password, null, {}) { error("destination opened") }
            }
            assertTrue(failure.message.orEmpty().contains("采集时间异常"))
            val valid = sample(id, courses = emptyList(), academic = rows)
            assertEquals(2, BackupMerge(owner, valid, archive).data.academic.size)
        }
    }

    @Test fun reasonableClockDriftStillAllowsExportAndRestore() {
        val time = System.currentTimeMillis() + 60_000L
        val exams = AcademicSection.Exams.encode(emptyList(), time)
        val data = sample(courses = emptyList(), academic = exams)
        data.checkAcademicTimes(time)
        assertThrows(BackupFailure::class.java) { data.checkAcademicTimes(time - 1) }
        val bytes = BackupCodec.encode(data, password)
        val decoded = BackupCodec.decodeForSchool(bytes.inputStream(), password, owner, school)
        val merged = BackupMerge(owner, decoded, LocalScheduleArchive(school, SdjuScheduleFormat))
        assertEquals(time, merged.data.academic.single().fetchedAt)
    }

    @Test fun academicOnlyRestoreRequiresBothIdentitiesAndExactLength() {
        val rows = AcademicSection.Exams.encode(emptyList(), 42)
        val bytes = BackupCodec.encode(sample(courses = emptyList(), academic = rows), password)
        assertEquals(14, bytes[7].toInt())
        val restored = BackupCodec.decodeForSchool(bytes.inputStream(), password, owner, school)
        assertEquals(1, restored.size)
        assertEquals(42L, AcademicSection.Exams.restore(restored.academic)!!.fetchedAt)
        assertThrows(BackupFailure::class.java) { BackupCodec.decode(bytes.inputStream(), password, owner) }
        assertThrows(BackupFailure::class.java) {
            BackupCodec.decodeForSchool(bytes.inputStream(), password, owner, SchoolId("another"))
        }
        assertThrows(BackupFailure::class.java) {
            BackupCodec.decodeForSchool(bytes.inputStream(), password, "another-student", school)
        }
        for (invalid in listOf(bytes.copyOf(bytes.lastIndex), bytes + byteArrayOf(1))) {
            assertThrows(BackupFailure::class.java) {
                BackupCodec.decodeForSchool(invalid.inputStream(), password, owner, school)
            }
        }
    }

    @Test fun omittedHistoricGradesAreReportedOnlyOnTheExportingDevice() {
        val grades = AcademicSection.Grades
        val terms = (1..128).map { GradeTerm("学期 $it", emptyList(), it.toString()) }
        val history = grades.encode(listOf(GradeTerm("旧学期", emptyList(), "129")), 1).drop(1)
        val rows = grades.encode(terms, 2) + AcademicSection.Exams.encode(emptyList(), 2) +
            AcademicSection.Plan.encode(TrainingPlan("示例", Credits("0", "0", "", "", emptyMap()), emptyList()), 2)
        val data = sample(academic = academicForExport(rows + history), omitted = 1)
        assertTrue(data.exportNotes().contains("1 个学期"))
        val bytes = BackupCodec.encode(data, password)
        val restored = BackupCodec.decodeForSchool(bytes.inputStream(), password, owner, school)
        assertEquals(0, restored.omittedGradeTerms)
        assertEquals(terms.map { it.semester }, grades.restore(restored.academic)!!.data.map { it.semester })
        assertFalse(restored.academic.any { it.key == "grade:129" })
    }

    @Test fun malformedAcademicRowsCannotReachTheWriterOrMergePlan() {
        val exams = AcademicSection.Exams.encode(emptyList(), 1).single()
        for (invalid in listOf(
            sample(omitted = 1),
            sample(academic = listOf(exams), omitted = -1),
            sample(academic = listOf(exams, exams)),
            sample(academic = List(AcademicRow.MAX_ROWS + 1) { AcademicRow("grade:$it", 1, exams.payload) }),
            sample(academic = listOf(AcademicRow("unknown", 1, exams.payload))),
            sample(academic = listOf(AcademicRow("exams", 0, exams.payload))),
            sample(academic = listOf(AcademicRow("exams", 1, exams.payload + byteArrayOf(1)))),
            sample(academic = listOf(AcademicRow("plan", 1, byteArrayOf(1)))),
        )) {
            assertThrows(BackupFailure::class.java) { invalid.checkContents() }
            assertThrows(BackupFailure::class.java) { BackupCodec.encode(invalid, password) }
        }
    }

    @Test fun scopedRecordsEnforceCountsRuleUniquenessLengthAndEndOfFile() {
        assertThrows(BackupFailure::class.java) {
            BackupCodec.encode(sample(courses = List(BackupCodec.MAX_COURSES + 1) { course }), password)
        }
        assertThrows(BackupFailure::class.java) { BackupCodec.encode(sample(rules = listOf(rule, rule)), password) }
        val bytes = BackupCodec.encode(sample(rules = listOf(rule), courses = emptyList()), password)
        for (invalid in listOf(
            bytes.copyOf().apply { fill(0, 8, 12) },
            bytes.copyOf(bytes.lastIndex),
            bytes + byteArrayOf(1),
        )) assertThrows(BackupFailure::class.java) {
            BackupCodec.decodeForSchool(invalid.inputStream(), password, owner, school)
        }
    }
}
