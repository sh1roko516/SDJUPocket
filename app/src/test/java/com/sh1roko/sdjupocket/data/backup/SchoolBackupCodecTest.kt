package com.sh1roko.sdjupocket.data.backup

import com.sh1roko.sdjupocket.automation.ReminderSettings
import com.sh1roko.sdjupocket.data.local.StudyCredentials
import com.sh1roko.sdjupocket.data.local.UserSettings
import com.sh1roko.sdjupocket.data.local.db.AcademicRow
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.RuleKind
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.data.repository.LocalSchedules
import com.sh1roko.sdjupocket.data.repository.LocalSchedulesCodec
import com.sh1roko.sdjupocket.data.repository.LocalTimetable
import com.sh1roko.sdjupocket.features.schedule.ImportedLesson
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.workspace.WorkspaceState
import java.io.ByteArrayOutputStream
import java.time.LocalTime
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
    ) = AccountBackup(owner, "", emptyList(), emptyList(), emptyList(), courses, rules = rules, school = school)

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

    @Test fun scheduleOnlyWriterAndDirectMergeRejectUnrelatedDomainsBeforeAccessingFiles() {
        val courses = listOf(course)
        for (invalid in listOf(
            AccountBackup(owner, "", emptyList(), emptyList(), listOf(BalanceSnapshot("2026-09-14", 2.0)), courses,
                school = school),
            AccountBackup(owner, "", emptyList(), emptyList(), emptyList(), courses, school = school,
                study = StudyCredentials("sample", "demo")),
            AccountBackup(owner, "", emptyList(), emptyList(), emptyList(), courses, school = school, legacyStudy = true),
            AccountBackup(owner, "", emptyList(), emptyList(), emptyList(), courses, school = school,
                academic = listOf(AcademicRow("exams", 1, byteArrayOf(0)))),
            AccountBackup(owner, "", emptyList(), emptyList(), emptyList(), courses, school = school,
                appearance = UserSettings(), workspace = WorkspaceState.migrate(), reminders = ReminderSettings()),
        )) {
            assertThrows(BackupFailure::class.java) { invalid.checkContents() }
            assertThrows(BackupFailure::class.java) {
                BackupCodec.write(invalid, password, null, {}) { error("unexpected document write") }
            }
        }
        val files = WallpaperFiles(temp.root.resolve("missing"), null, null)
        assertThrows(BackupFailure::class.java) {
            BackupCodec.write(sample(), password, files, {}) { error("unexpected document write") }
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
