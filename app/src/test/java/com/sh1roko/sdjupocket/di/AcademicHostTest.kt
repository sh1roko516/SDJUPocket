package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.data.local.db.AcademicRestores
import com.sh1roko.sdjupocket.contracts.academic.*
import com.sh1roko.sdjupocket.data.local.db.AcademicRow
import com.sh1roko.sdjupocket.data.mapping.AcademicSection
import com.sh1roko.sdjupocket.data.mapping.validate
import com.sh1roko.sdjupocket.data.session.AccountLifetime
import com.sh1roko.sdjupocket.features.academic.AcademicCapabilities
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.modules.ModuleStore
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class AcademicHostTest {
    private class Local<T : Any>(val data: T? = null) : AcademicCache<T> {
        override suspend fun read() = data?.let { AcademicSnapshot(it, 12L) }
        override suspend fun save(data: T, fetchedAt: Long, expectedRevision: Long, committed: () -> Unit) = error("must remain offline")
    }

    private val accounts = AccountLifetime()
    private val modules = ModuleStore(ModuleSnapshot(), {})
    private var opens = 0
    private val services = AccountServices(accounts, modules, Builtin.Academic, AcademicCapabilities.reader) {
        opens++
        val exam = Exam("A", "", "", "", emptyMap())
        val storage = AcademicStorage(Local(listOf(ExamGroup(false, listOf(exam), emptyList()))), Local(), Local())
        academicRuntime(storage)
    }

    @Test fun graphIsLazyAndSharedWithinOneActiveAccount() = runBlocking {
        val first = services.current()
        assertSame(first, services.current())
        assertEquals(0, opens)
        assertEquals("A", first.read { exams.refresh()!!.data.single().entries.single().title })
        assertNull(first.read { grades.cached() })
        assertEquals(1, opens)
        accounts.rotate(0L) {}
        assertFalse(first.current())
        assertTrue(runCatching { first.read { plan.cached() } }.exceptionOrNull() is CancellationException)
        assertEquals(12L, services.current().read { exams.cached()!!.fetchedAt })
        assertEquals(2, opens)
        accounts.rotate(1L) {}
        Unit
    }

    @Test fun disableCancelsInFlightAndReactivationCannotResurrectOldReaders() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val first = services.current()
        val job = launch {
            first.read {
                entered.complete(Unit)
                awaitCancellation()
            }
        }
        withTimeout(5_000) { entered.await() }
        assertTrue(modules.setEnabled(Builtin.Academic, false, modules.current))
        val off = services.current()
        assertTrue(runCatching { off.read { exams.cached() } }.exceptionOrNull() is CancellationException)
        assertTrue(modules.setEnabled(Builtin.Academic, true, modules.current))
        withTimeout(5_000) { job.join() }
        assertTrue(job.isCancelled)
        assertFalse(first.current())
        assertFalse(off.current())
        assertEquals(1, opens)
        assertNull(services.current().read { plan.cached() })
        assertEquals(2, opens)
        accounts.rotate(0L) {}
        Unit
    }

    @Test fun switchingBeforeFirstReadNeverBuildsAGraphFromTheNextLogin() = runBlocking {
        val first = services.current()
        accounts.rotate(0L) {}
        accounts.rotate(1L) {}
        assertTrue(runCatching { first.read { exams.refresh() } }.exceptionOrNull() is CancellationException)
        assertEquals(0, opens)
    }

    @Test fun unsavedGradesSurviveRepeatedPartialWritesWithTheRealRowFormat() = runBlocking {
        fun term(id: String, score: String) =
            GradeTerm(id, listOf(Grade("课程", score, true, "1", "", emptyMap())), id)
        val cache = AcademicSection.Grades
        val rows = cache.encode(listOf(term("1", "70")), 1L).associateBy { it.key }.toMutableMap()
        val memory = object : AcademicCache<List<GradeTerm>> {
            var full = true
            override suspend fun read() = cache.restore(rows.values.toList())
            override suspend fun save(data: List<GradeTerm>, fetchedAt: Long, expectedRevision: Long, committed: () -> Unit) {
                if (full) throw java.io.IOException("full")
                cache.encode(data, fetchedAt).forEach { rows[it.key] = it }
                committed()
            }
        }
        val source = object : AcademicSource {
            override suspend fun exams() = error("not requested")
            override suspend fun plan() = error("not requested")
            override suspend fun grades() = if (memory.full) listOf(term("1", "95")) else
                listOf(GradeTerm("1", emptyList(), "1", "offline"), term("2", "82"))
        }
        val runtime = academicRuntime(AcademicStorage(Local(), memory, Local()), source)
        try {
            val grades = runtime.app.child().service(Builtin.Academic.id, AcademicCapabilities.reader).grades
            assertEquals(AcademicOrigin.UNSAVED, grades.refresh()!!.origin)
            memory.full = false
            repeat(2) {
                val terms = grades.refresh()!!.data
                assertEquals("95", terms.first().entries.single().score)
                assertNotNull(terms.first().problem)
                assertEquals("82", terms.last().entries.single().score)
            }
            assertEquals("70", memory.read()!!.data.first().entries.single().score)
        } finally {
            runtime.app.close()
        }
    }

    @Test fun recoveryOnlyInvalidatesTheAffectedCampusAccountAndSection() {
        val revisions = AcademicRestores()
        revisions.record("A", setOf("grades", "grade:1", "grade:2"))
        revisions.record("A", setOf("grade:2"))
        revisions.record("B", setOf("plan"))
        assertEquals(2L, revisions.version("A", "grades"))
        assertEquals(0L, revisions.version("B", "grades"))
        assertEquals(0L, revisions.version("A", "plan"))
        assertEquals(0L, revisions.version("A", "exams"))
        assertEquals(1L, revisions.version("B", "plan"))
    }

    @Test fun damagedTermDoesNotHideOtherGradesOrPassArchiveValidation() {
        val terms = listOf("1", "2").map {
            GradeTerm(it, listOf(Grade("示例", "85", true, "1", "3.4", emptyMap())), it)
        }
        val rows = AcademicSection.Grades.encode(terms, 10L).toMutableList()
        rows[1] = AcademicRow("grade:1", 10L, byteArrayOf(1, 0))
        assertTrue(runCatching { rows[1].validate() }.isFailure)
        val data = AcademicSection.Grades.restore(rows)!!.data
        assertNotNull(data[0].problem)
        assertTrue(data[0].entries.isEmpty())
        assertNull(data[1].problem)
        assertEquals("3.40", data[1].gpa.average.toString())
    }
}
