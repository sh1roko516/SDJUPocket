package com.sh1roko.sdjupocket.data.backup

import com.sh1roko.sdjupocket.contracts.academic.Credits
import com.sh1roko.sdjupocket.contracts.academic.Grade
import com.sh1roko.sdjupocket.contracts.academic.GradeTerm
import com.sh1roko.sdjupocket.contracts.academic.TrainingPlan
import com.sh1roko.sdjupocket.data.local.db.AcademicHeader
import com.sh1roko.sdjupocket.data.local.db.AcademicRow
import com.sh1roko.sdjupocket.data.mapping.AcademicSection
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun academicForExport(rows: List<AcademicRow>): List<AcademicRow> {
    val byKey = rows.associateBy { it.key }
    val headers = rows.map { AcademicHeader(it.key, it.fetchedAt, it.payload.size) }
    fun read(keys: List<String>) = if (keys.size == rows.size) rows else keys.map(byKey::getValue)
    val export = academicForExport(headers, read = ::read)
    export.verifyOmitted({}, ::read)
    return export.rows
}

class AcademicArchiveTest {
    private val grades = AcademicSection.Grades
    private val password = "example-password".toCharArray()

    private fun term(id: Int, problem: String? = null) = GradeTerm(
        "学期 $id", listOf(Grade("课程", "85", true, "2", "", emptyMap())), id.toString(), problem,
    )

    private fun rows(ids: IntRange, time: Long) = grades.encode(ids.map { term(it) }, time)

    private fun backup(rows: List<AcademicRow>, omitted: Int = 0) =
        AccountBackup("demo", "", emptyList(), emptyList(), emptyList(), emptyList(),
            academic = rows, omittedGradeTerms = omitted)

    private fun roundTrip(rows: List<AcademicRow>, omitted: Int = 0): List<AcademicRow> {
        val data = backup(rows, omitted)
        if (omitted > 0) assertTrue(data.exportNotes().contains("$omitted 个学期"))
        val bytes = BackupCodec.encode(data, password)
        assertEquals(4, bytes[7].toInt())
        val restored = BackupCodec.decode(bytes.inputStream(), password, "demo")
        assertEquals("", restored.exportNotes())
        return restored.academic
    }

    // Like BackupDatabase.mergeNewer, rows compete by key and only a newer timestamp replaces a row.
    private fun merge(first: List<AcademicRow>, second: List<AcademicRow>): List<AcademicRow> {
        val result = first.associateBy { it.key }.toMutableMap()
        for (row in second) {
            val old = result[row.key]
            if (old == null || old.fetchedAt < row.fetchedAt) result[row.key] = row
        }
        return result.values.toList()
    }

    @Test fun twoValidArchivesCanExceedTheWireLimitAfterMerge() {
        val first = roundTrip(rows(1..66, 10))
        val second = roundTrip(rows(67..132, 20))
        val merged = merge(first, second)
        assertEquals(133, merged.size)
        assertThrows(BackupFailure::class.java) { BackupCodec.encode(backup(merged), password) }

        val selected = academicForExport(merged)
        val restored = roundTrip(selected, merged.size - selected.size)
        assertEquals(131, restored.size)
        assertEquals((67..132).map { it.toString() }, grades.restore(restored)!!.data.map { it.semester })
        val previous = first.drop(1).mapTo(hashSetOf()) { it.key }
        assertEquals(64, restored.count { it.key in previous })
        assertEquals(selected.map { it.key }.toSet(), academicForExport(merged.reversed()).map { it.key }.toSet())
        assertEquals(133, merged.size)
    }

    @Test fun theFullCurrentIndexCanUseEveryAvailableSlot() {
        val exams = AcademicSection.Exams.encode(emptyList(), 20)
        val plan = AcademicSection.Plan.encode(TrainingPlan("方案", Credits("1", "0", "", "", emptyMap()), emptyList()), 20)
        val current = rows(1..128, 20) + exams + plan
        val unexpected = rows(129..130, 30).drop(1)
        assertEquals(current, academicForExport(unexpected + current))
    }

    @Test fun aFailedTermKeepsItsOlderRowAheadOfNewerUnlistedTerms() {
        val old = rows(1..1, 1)
        val history = rows(2..128, 20) + rows(129..131, 30).drop(1)
        val current = grades.encode(listOf(term(1, "失败"), term(132, "失败")), 40)
        val exams = AcademicSection.Exams.encode(emptyList(), 40)
        val plan = AcademicSection.Plan.encode(TrainingPlan("方案", Credits("1", "0", "", "", emptyMap()), emptyList()), 40)
        val merged = merge(merge(old, history), current) + exams + plan
        val selected = academicForExport(merged)
        assertEquals(AcademicRow.MAX_ROWS, selected.size)
        assertEquals(40L, AcademicSection.Exams.restore(selected)!!.fetchedAt)
        assertEquals(40L, AcademicSection.Plan.restore(selected)!!.fetchedAt)
        assertEquals(1L, selected.single { it.key == "grade:1" }.fetchedAt)
        assertEquals(3, selected.count { it.fetchedAt == 30L })
        val terms = grades.restore(selected)!!.data
        assertEquals("85", terms.first().entries.single().score)
        assertNotNull(terms.first().problem)
        assertEquals(0, terms.last().entries.size)
        assertNotNull(terms.last().problem)
    }

    @Test fun withinLimitUnlistedRowsCanStillFillAnotherDevicesIncompleteIndex() {
        val incoming = rows(1..128, 10) + rows(129..130, 5).drop(1)
        assertEquals(AcademicRow.MAX_ROWS, incoming.size)
        assertSame(incoming, academicForExport(incoming))
        val newer = grades.encode(listOf(term(130, "失败")), 20)
        val terms = grades.restore(merge(newer, incoming))!!.data
        assertEquals("85", terms.single().entries.single().score)
        assertNotNull(terms.single().problem)
    }

    @Test fun aClockCorrectionCannotMakeRetainedGradesLookFresh() {
        val index = grades.encode(listOf(term(1, "失败"), term(2)), 100L)
        for (time in listOf(90L, 110L, Long.MAX_VALUE)) {
            val saved = rows(1..1, time).last()
            val restored = grades.restore(index + saved)!!.data
            assertNotNull(restored.first().problem)
            assertEquals("85", restored.first().entries.single().score)
            assertEquals("2", restored.last().semester)
            assertNull(restored.last().problem)
        }
        val current = grades.restore(index + rows(1..1, 100L).last())!!.data
        assertEquals(listOf("1", "2"), current.map { it.semester })
        assertTrue(current.all { it.problem == null })
    }

    @Test fun currentResultsReadOnlyTheIndexAndTheListedTerms() {
        val index = rows(65..68, 40).first()
        val stored = (rows(1..128, 10) + index).associateBy { it.key }
        val requested = mutableListOf<List<String>>()
        val result = grades.records { keys ->
            requested.add(keys)
            keys.mapNotNull { stored[it] }
        }
        assertEquals(listOf(listOf("grades"), (65..68).map { "grade:$it" }), requested)
        assertEquals((65..68).map { it.toString() }, grades.restore(result)!!.data.map { it.semester })
        assertEquals(1, grades.records { listOf(grades.encode(emptyList(), 1).single()) }.size)
        assertTrue(grades.records { emptyList() }.isEmpty())
    }

    @Test fun aLongArchiveChecksDiscardedRowsInSmallBatchesWithoutLoadingAllBlobsAtOnce() {
        val data = (1..10).flatMap { rows((it * 100)..(it * 100 + 99), it.toLong()).drop(1) } +
            rows(100..101, 20).first()
        val byKey = data.associateBy { it.key }
        val requests = mutableListOf<Int>()
        fun read(keys: List<String>): List<AcademicRow> {
            requests.add(keys.size)
            return keys.reversed().map(byKey::getValue)
        }
        val snapshot = academicForExport(data.map { AcademicHeader(it.key, it.fetchedAt, it.payload.size) }, read = ::read)
        val selected = snapshot.rows
        assertEquals(listOf(1, AcademicRow.MAX_ROWS), requests)
        assertEquals(870, snapshot.omittedCount)
        snapshot.verifyOmitted({}, ::read)
        assertEquals(AcademicRow.MAX_ROWS, selected.size)
        assertEquals(listOf("100", "101"), grades.restore(selected)!!.data.map { it.semester })
        assertTrue(requests.drop(2).all { it <= 4 })
        assertEquals(data.size + 1, requests.sum())
        val huge = (1..17).map { AcademicHeader("grade:$it", 1L, AcademicRow.MAX_BYTES) }
        assertThrows(BackupFailure::class.java) { academicForExport(huge) { error("must not load payloads") } }
    }

    @Test fun historyVerificationHonorsCancellationAndRefusesRacedRows() {
        val history = rows(1..128, 10).drop(1) + rows(129..145, 15)
        val byKey = history.associateBy { it.key }
        val headers = history.map { AcademicHeader(it.key, it.fetchedAt, it.payload.size) }
        val snapshot = academicForExport(headers) { keys -> keys.map(byKey::getValue) }
        var batches = 0
        assertThrows(CancellationException::class.java) {
            snapshot.verifyOmitted({ if (batches == 1) throw CancellationException() }) { keys ->
                batches++
                keys.map(byKey::getValue)
            }
        }
        assertEquals(1, batches)
        assertThrows(BackupFailure::class.java) { snapshot.verifyOmitted({}) { emptyList() } }
        assertThrows(BackupFailure::class.java) {
            snapshot.verifyOmitted({}) { keys ->
                keys.map { AcademicRow(it, 99, byKey.getValue(it).payload) }
            }
        }
    }

    @Test fun onlyExplicitConsentCanOmitOutOfRangeTermsOutsideTheCurrentIndex() {
        val stale = rows(1..1, Long.MAX_VALUE).last()
        val current = rows(2..3, 10)
        fun snapshot(data: List<AcademicRow>, consent: Boolean = false): AcademicExport {
            val byKey = data.associateBy { it.key }
            val headers = data.map { AcademicHeader(it.key, it.fetchedAt, it.payload.size) }
            fun read(keys: List<String>) = keys.map(byKey::getValue)
            return academicForExport(headers, consent, ::read).also { it.verifyOmitted({}, ::read) }
        }
        for (eligible in listOf(current, current + rows(4..131, 20).drop(1))) {
            val rows = eligible + stale
            val error = assertThrows(BackupFailure::class.java) { snapshot(rows) }
            assertTrue(error.maySkipFutureHistory)
            val retry = snapshot(rows, consent = true)
            assertEquals(1, retry.futureCount)
            assertEquals(1, retry.omittedCount)
            assertEquals(eligible.map { it.key }.toSet(), retry.rows.map { it.key }.toSet())
        }
        val nowListed = listOf(rows(1..1, 10).first(), stale)
        val futureExam = AcademicSection.Exams.encode(emptyList(), Long.MAX_VALUE)
        val corrupt = AcademicRow(stale.key, stale.fetchedAt, byteArrayOf(0))
        for (data in listOf(nowListed, listOf(stale), current + stale + futureExam, current + corrupt)) {
            val error = assertThrows(BackupFailure::class.java) { snapshot(data, consent = true) }
            assertFalse(error.maySkipFutureHistory)
        }
    }

    @Test fun oversizedSnapshotsCannotGuessTheIndexOrDiscardInvalidRows() {
        val history = rows(1..128, 10).drop(1) + rows(129..132, 15).drop(1)
        val index = rows(1..1, 20).first()
        val broken = AcademicRow("grades", 20, byteArrayOf(1, 0))
        val invalid = AcademicRow("grade:133", 1, byteArrayOf(1, 0))
        for (rows in listOf(history, history + broken, history + index + index, history + index + invalid)) {
            assertThrows(BackupFailure::class.java) { academicForExport(rows) }
        }
    }
}
