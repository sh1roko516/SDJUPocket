package com.sh1roko.sdjupocket.data.mapping

import com.sh1roko.sdjupocket.contracts.academic.Exam
import com.sh1roko.sdjupocket.contracts.academic.ExamGroup
import com.sh1roko.sdjupocket.data.local.db.AcademicRestores
import com.sh1roko.sdjupocket.data.local.db.EXAM_TABLES_KEY
import com.sh1roko.sdjupocket.data.local.db.ExamTables
import com.sh1roko.sdjupocket.data.local.db.FileExam
import com.sh1roko.sdjupocket.platform.runtime.DelimitedTable
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.ui.screen.upcomingExams
import com.sh1roko.sdjupocket.ui.viewmodel.AcademicState
import com.sh1roko.sdjupocket.ui.viewmodel.ExamFiles
import com.sh1roko.sdjupocket.ui.viewmodel.withFiles
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ExamTableImportTest {
    private val day = LocalDate.of(2027, 1, 10)
    private val now = day.atTime(8, 59)
    private val first = FileExam("高数", day, LocalTime.of(9, 0), LocalTime.of(10, 30), "甲楼", "闭卷", "08")
    private val second = first.copy(name = "英语", date = day.plusDays(1))
    private val one = ExamTables.EMPTY.append(listOf(first))
    private val two = one.append(listOf(second))
    private val school = Exam("高数", "统考", "2027年1月10日 9：00 ~ 11:00", "教务考场", mapOf("座号" to "19"))
    private val rows = listOf(ExamGroup(false, listOf(school), listOf("请提前到场")))

    private fun preview(csv: String) = DelimitedTable.read(csv.byteInputStream()).let { table ->
        table.project(examTableFields, table.suggest(examTableFields), ::fileExam)
    }

    @Test fun mapsHeadersAndDiscardsUnknownColumnsAndDuplicates() {
        val row = "高数,$day,09:00,10:30,甲楼,闭卷,08,丢弃"
        val exams = preview("考试,考试日期,开考时间,结束,考场,考试类型,座次,备注\n$row\n$row")
        assertEquals(1, exams.duplicates)
        assertEquals(first, exams.records.single())
        assertEquals("", preview("name,date,start,end\n高数,$day,09:00,10:30").records.single().seat)
        assertArrayEquals(one.encode(), ExamTables.EMPTY.append(exams.records).encode())
        assertFalse(first.toString().contains("高数"))
    }

    @Test fun rejectsBadTimesAndConflictsWithoutOverwriting() {
        for (end in listOf("09:00", "08:59", "09:60", "10:30:01", "24:00")) {
            val failure = assertThrows(IllegalArgumentException::class.java) {
                preview("名称,日期,开始,结束\n高数,$day,09:00,11:00\n英语,$day,09:00,$end")
            }
            assertTrue(failure.message.orEmpty().contains("第 3 行"))
        }
        val moved = first.copy(place = "乙楼")
        assertThrows(IllegalArgumentException::class.java) { ExamTables.EMPTY.append(listOf(first, moved)) }
        assertThrows(IllegalArgumentException::class.java) { one.append(listOf(moved)) }
        assertArrayEquals(two.encode(), one.append(listOf(moved, second)).encode())
    }

    @Test fun priorityPreservesOriginalFieldsStatusAndNotesWithoutTouchingCache() {
        val combined = projectExams(rows, two, now)
        assertEquals(1, combined.hidden)
        assertEquals(1, combined.files)
        val group = combined.groups!!.single()
        assertSame(school, group.entries.first())
        assertEquals("本地表格", group.entries.last().fields["来源"])
        assertEquals("08", group.entries.last().fields["座位号"])
        assertEquals(rows.single().notes, group.notes)
        assertSame(school, rows.single().entries.single())
        assertSame(rows, projectExams(rows, one, now).groups)
        assertEquals(0, projectExams(rows, two.toggle(0, false), now).hidden)
        assertSame(rows, projectExams(rows, two.remove(1), now).groups)
        assertEquals(2, projectExams(emptyList(), two, now).files)
        val finished = listOf(ExamGroup(true, listOf(school), emptyList()))
        assertSame(finished, projectExams(finished, one, now).groups)
    }

    @Test fun retainsOfficialRepeatsAndNeverGuessesFromOnlyTheTitle() {
        val undated = Exam(first.name, "", "待定", "", emptyMap())
        val timed = Exam(first.name, "", "2027-01-10", "", emptyMap())
        val ambiguous = listOf(ExamGroup(false, listOf(undated, timed, school, school), emptyList()))
        val merged = projectExams(ambiguous, two, now)
        assertEquals(5, merged.groups!!.single().entries.size)
        assertEquals(1, merged.hidden)
        val extra = projectExams(listOf(ExamGroup(false, listOf(undated, timed), emptyList())), one, now)
        assertEquals(1, extra.files)
    }

    @Test fun classifiesLocalEndAndSharesOrderingWithLegacyOverview() {
        val before = projectExams(null, two, day.atTime(10, 29)).groups!!
        assertEquals(listOf("高数", "英语"), upcomingExams(before, now).map { it.title })
        assertEquals(listOf("英语"), upcomingExams(before, day.atTime(first.end)).map { it.title })
        val after = projectExams(null, two, day.atTime(first.end)).groups!!
        assertEquals(listOf(false, true), after.map { it.finished })
        assertEquals("高数", after.last().entries.single().title)
        assertNull(projectExams(null, one.toggle(0, false), now).groups)
    }

    @Test fun partialFailureKeepsSchoolFreshnessSeparateAndCorrectlyReverts() {
        val offline = AcademicState<List<ExamGroup>>(error = "断网")
        val local = offline.withFiles(ExamFiles(0, two), now)
        assertEquals("断网", local.error)
        assertNull(local.updated)
        assertEquals(0L, local.fetchedAt)
        assertTrue(local.needsRefresh())
        assertNull(offline.data)
        val stored = AcademicState(rows, loading = true, updated = "1月8日", fetchedAt = 234L)
        val mixed = stored.withFiles(ExamFiles(0, two), now)
        assertTrue(mixed.loading)
        assertEquals(234L, mixed.fetchedAt)
        assertEquals("1月8日", mixed.updated)
        assertSame(stored, stored.withFiles(ExamFiles(1, ExamTables.EMPTY), now))
        assertSame(rows, stored.withFiles(ExamFiles(2, null, corrupted = true), now).data)
    }

    @Test fun backupMergeIsIdempotentKeepsExistingChoicesAndCanRemoveOneBatch() {
        val local = one.toggle(0, false)
        val combined = local.merge(ExamTables.decode(two.encode()))
        assertEquals(2, combined.count)
        assertFalse(combined.batches.first().enabled)
        assertTrue(combined.batches.last().enabled)
        assertSame(combined, combined.merge(two))
        assertArrayEquals(local.encode(), combined.remove(1).encode())
        assertArrayEquals(combined.encode(), ExamTables.decode(combined.encode()).encode())
    }

    @Test fun refusesDamagedOrOversizedArchivesAndExcessBatches() {
        val bytes = one.encode()
        for (bad in listOf(
            bytes.copyOf(bytes.size - 1), bytes + 0.toByte(), byteArrayOf(2, 0),
            bytes.clone().also { it[2] = 2 }, ByteArray(ExamTables.MAX_BYTES + 1),
        )) assertThrows(IllegalArgumentException::class.java) { ExamTables.decode(bad) }
        val full = ExamTables.EMPTY.append(List(1024) { first.copy(date = day.plusDays(it.toLong())) })
        assertEquals(1024, ExamTables.decode(full.encode()).count)
        assertThrows(IllegalArgumentException::class.java) { full.merge(two) }
        val batches = (0 until 32).fold(ExamTables.EMPTY) { current, i -> current.append(listOf(first.copy(name = "$i"))) }
        assertThrows(IllegalArgumentException::class.java) { batches.append(listOf(first)) }
    }

    @Test fun csvAndBinaryBackupsRejectDirectionalControlsAndLineSeparators() {
        fun payload(title: String): ByteArray {
            val out = ByteArrayOutputStream()
            DataOutputStream(out).use {
                it.writeByte(1)
                it.writeByte(1)
                it.writeBoolean(true)
                it.writeShort(1)
                it.writeUTF(title)
                it.writeInt(day.toEpochDay().toInt())
                it.writeShort(540)
                it.writeShort(630)
                repeat(3) { _ -> it.writeUTF("") }
            }
            return out.toByteArray()
        }
        val header = "名称,日期,开始,结束\n"
        for (control in listOf('\u0000', '\u200F', '\u202E', '\u2069', '\u2028', '\u2029')) {
            val name = "高${control}数"
            assertThrows(IllegalArgumentException::class.java) { preview("$header$name,$day,09:00,10:30") }
            assertThrows(IllegalArgumentException::class.java) { ExamTables.decode(payload(name)) }
        }
        assertThrows(IllegalArgumentException::class.java) { ExamTables.decode(payload("\uD800")) }
        assertEquals(1, ExamTables.decode(payload("数学📖")).count)
    }

    @Test fun localRevisionCannotInvalidateSchoolExamReadersOrOtherOwners() {
        val signals = AcademicRestores()
        val school = SchoolId.Sdju
        signals.record(school, "a", setOf(EXAM_TABLES_KEY))
        assertEquals(1L, signals.version(school, "a", EXAM_TABLES_KEY))
        assertEquals(0L, signals.version(school, "a", "exams"))
        assertEquals(0L, signals.version(school, "b", EXAM_TABLES_KEY))
        assertEquals(0L, signals.version(SchoolId("another"), "a", EXAM_TABLES_KEY))
    }
}
