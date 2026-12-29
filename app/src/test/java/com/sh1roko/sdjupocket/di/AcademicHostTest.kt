package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.adapters.sdju.academic.SdjuAcademicPage
import com.sh1roko.sdjupocket.adapters.sdju.academic.SdjuAcademicSession
import com.sh1roko.sdjupocket.adapters.sdju.academic.SdjuAcademicSource
import com.sh1roko.sdjupocket.contracts.academic.*
import com.sh1roko.sdjupocket.data.local.db.AcademicRestores
import com.sh1roko.sdjupocket.data.local.db.AcademicRow
import com.sh1roko.sdjupocket.data.mapping.AcademicSection
import com.sh1roko.sdjupocket.data.mapping.validate
import com.sh1roko.sdjupocket.data.session.AccountLifetime
import com.sh1roko.sdjupocket.features.academic.AcademicCapabilities
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.school.SchoolId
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

    @Test fun onlineAndLegacyRowsGroupRepeatedExamTablesIdentically() = runBlocking {
        fun table(course: String) = """
            <table class="exam-table">
            <tr><td>课程名称</td><td>考试时间</td></tr>
            <tr><td>$course</td><td>周三</td></tr>
            <tr><td colspan=2>携带证件</td></tr></table>
        """
        val names = listOf("数学", "英语")
        val source = SdjuAcademicSource {
            object : SdjuAcademicSession {
                override suspend fun login() = "[]"
                override suspend fun read(path: String, referer: String?) =
                    SdjuAcademicPage(path, names.joinToString("", transform = ::table))
            }
        }
        val groups = names.map { ExamGroup(false, listOf(Exam(it, "", "周三", "", emptyMap())), listOf("携带证件")) }
        val cache = AcademicSection.Exams
        val restored = cache.restore(cache.encode(groups, 1L))!!.data.single()
        val online = source.exams().single()
        assertEquals(names, online.entries.map { it.title })
        assertEquals(names, restored.entries.map { it.title })
        assertEquals(online.notes, restored.notes)
    }

    @Test fun cacheDoesNotOpenOrWaitForTheSchoolSession() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var sessionOpens = 0
        val source = SdjuAcademicSource {
            sessionOpens++
            object : SdjuAcademicSession {
                override suspend fun login(): String {
                    entered.complete(Unit)
                    release.await()
                    throw java.io.IOException("offline")
                }

                override suspend fun read(path: String, referer: String?) = error("login failed")
            }
        }
        val storage = AcademicStorage(Local(emptyList()), Local(emptyList()), Local())
        val runtime = academicRuntime(storage, source)
        try {
            val reader = runtime.app.child().service(Builtin.Academic.id, AcademicCapabilities.reader)
            assertEquals(12L, reader.exams.cached()!!.fetchedAt)
            assertEquals(0, sessionOpens)
            val refresh = async { runCatching { reader.plan.refresh() }.exceptionOrNull() }
            withTimeout(5_000) { entered.await() }
            assertEquals(12L, withTimeout(5_000) { reader.grades.cached() }!!.fetchedAt)
            assertNull(withTimeout(5_000) { reader.plan.cached() })
            release.complete(Unit)
            assertTrue(refresh.await() is java.io.IOException)
            assertEquals(1, sessionOpens)
            assertEquals(12L, reader.grades.cached()!!.fetchedAt)
        } finally {
            release.complete(Unit)
            runtime.app.close()
        }
    }

    @Test fun unreadableSchoolIndexNeverReplacesCachedGrades() = runBlocking {
        val previous = GradeTerm("秋", listOf(Grade("数学", "85", true, "2", "", emptyMap())), "1")
        val storage = AcademicStorage(Local(), Local(listOf(previous)), Local())
        val source = SdjuAcademicSource {
            object : SdjuAcademicSession {
                override suspend fun login() = "[]"
                override suspend fun read(path: String, referer: String?) = SdjuAcademicPage(
                    "$path/42",
                    """<select id="semester"><option value="bad">秋季</option></select>""",
                )
            }
        }
        val runtime = academicRuntime(storage, source)
        try {
            val grades = runtime.app.child().service(Builtin.Academic.id, AcademicCapabilities.reader).grades
            val original = grades.cached()
            assertTrue(runCatching { grades.refresh() }.exceptionOrNull() is AcademicError)
            assertSame(original, grades.cached())
            assertSame(previous, grades.cached()!!.data.single())
        } finally {
            runtime.app.close()
        }
    }

    @Test fun missingTermKeepsItsRowAcrossReopenWhileExplicitEmptyAndPublishedTermsUpdate() = runBlocking {
        val section = AcademicSection.Grades
        val old = listOf("1", "2", "3").map { id ->
            GradeTerm(id, listOf(Grade("课程", "82", true, "2", "3.0", emptyMap())), id)
        }
        val rows = section.encode(old, 1L).associateBy { it.key }.toMutableMap()
        val cache = object : AcademicCache<List<GradeTerm>> {
            override suspend fun read() = section.restore(rows.values.toList())
            override suspend fun save(data: List<GradeTerm>, fetchedAt: Long, expectedRevision: Long, committed: () -> Unit) {
                section.encode(data, fetchedAt).forEach { rows[it.key] = it }
                committed()
            }
        }
        val source = SdjuAcademicSource {
            object : SdjuAcademicSession {
                override suspend fun login() = "[]"
                override suspend fun read(path: String, referer: String?): SdjuAcademicPage {
                    val body = when {
                        path.endsWith("/sheet") -> """<script>var studentId = 42;</script>
                            <select id="semester"><option value="1">秋</option>
                            <option value="2">春</option><option value="3">夏</option></select>"""
                        path.contains("get-not-retake-grade") -> """{"notRetakeGradeIds":[]}"""
                        path.endsWith("semester=1") -> """{"semesterId2studentGrades":{}}"""
                        path.endsWith("semester=2") -> """{"semesterId2studentGrades":{"2":[]}}"""
                        path.endsWith("semester=3") -> """{"semesterId2studentGrades":{"3":[
                            {"courseName":"课程","published":true,"gaGrade":"90","credits":2,"gp":4.2},
                            {"published":false,"gaGrade":"75"}]}}"""
                        else -> error("Unexpected academic request")
                    }
                    return SdjuAcademicPage(path, body)
                }
            }
        }
        val runtime = academicRuntime(AcademicStorage(Local(), cache, Local()), source)
        try {
            val grades = runtime.app.child().service(Builtin.Academic.id, AcademicCapabilities.reader).grades
            val current = grades.refresh()!!
            assertEquals(AcademicOrigin.SYNCED, current.origin)
            assertEquals(1L, rows.getValue("grade:1").fetchedAt)
            for (terms in listOf(current.data, cache.read()!!.data)) {
                val (missing, empty, updated) = terms
                assertEquals("82", missing.entries.single().score)
                assertNotNull(missing.problem)
                assertTrue(empty.entries.isEmpty())
                assertNull(empty.problem)
                assertEquals("90", updated.entries.single().score)
                assertEquals("4.20", updated.gpa.average?.toPlainString())
            }
        } finally {
            runtime.app.close()
        }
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
        val a = AcademicUpdates(SchoolId.Sdju, "A") { revisions }
        val b = AcademicUpdates(SchoolId.Sdju, "B") { revisions }
        val otherSchool = SchoolId("example")
        val other = AcademicUpdates(otherSchool, "A") { revisions }
        val gradeCatalog = a.grades
        val exams = a.exams
        val otherPlan = b.plan
        revisions.record(SchoolId.Sdju, "A", setOf("grades", "grade:1", "grade:2"))
        revisions.record(SchoolId.Sdju, "A", setOf("grade:2"))
        revisions.record(SchoolId.Sdju, "B", setOf("plan"))
        assertEquals(0L, other.grades.value)
        revisions.record(otherSchool, "A", setOf("grade:1", "grade:2", "plan", "exams"))
        assertEquals(1L, other.grades.value)
        assertEquals(1L, other.plan.value)
        assertEquals(1L, other.exams.value)
        assertEquals(2L, gradeCatalog.value)
        assertEquals(0L, exams.value)
        assertEquals(1L, otherPlan.value)
        assertEquals(0L, b.grades.value)
        assertEquals(2L, revisions.version(SchoolId.Sdju, "A", "grades"))
        assertEquals(0L, revisions.version(SchoolId.Sdju, "B", "grades"))
        assertEquals(0L, revisions.version(SchoolId.Sdju, "A", "plan"))
        assertEquals(0L, revisions.version(SchoolId.Sdju, "A", "exams"))
        assertEquals(1L, revisions.version(SchoolId.Sdju, "B", "plan"))
    }

    @Test fun unrepresentableSemesterKeysCannotOverwriteTheLastReadableGradeIndex() {
        fun term(id: String) = GradeTerm("同名学期", emptyList(), id)
        val grades = AcademicSection.Grades
        for (invalid in listOf("", " 1", "grade:2", "9".repeat(21))) {
            assertThrows(IllegalArgumentException::class.java) { grades.encode(listOf(term(invalid)), 1L) }
        }
        assertThrows(IllegalArgumentException::class.java) { grades.encode(listOf(term("1"), term("1")), 1L) }
        val valid = grades.encode(listOf(term("1"), term("2")), 1L)
        assertEquals(listOf("1", "2"), grades.restore(valid)!!.data.map { it.semester })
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
