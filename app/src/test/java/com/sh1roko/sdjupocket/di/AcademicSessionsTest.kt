package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.contracts.academic.*
import com.sh1roko.sdjupocket.data.local.db.AcademicRestores
import com.sh1roko.sdjupocket.data.session.AcademicAccount
import com.sh1roko.sdjupocket.data.session.AccountLifetime
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.school.SchoolSource
import com.sh1roko.sdjupocket.school.SchoolSources
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class AcademicSessionsTest {
    private class Section<T : Any>(private val account: AcademicAccount, private val local: T? = null) : AcademicCache<T> {
        override suspend fun read() = local?.let { AcademicSnapshot(it, 1L) }
        override suspend fun save(data: T, fetchedAt: Long, expectedRevision: Long, committed: () -> Unit) {
            account.commit(currentCoroutineContext(), committed)
        }
    }

    private val a = SchoolId.Sdju
    private val b = SchoolId("other")
    private val offline = SchoolId("offline")
    private val modules = ModuleStore(ModuleSnapshot(), {})
    private val accounts = AccountLifetime()
    private val changes = AcademicRestores()
    private var login = "same"
    private val opened = mutableListOf<SchoolId>()
    private val stores = mutableListOf<AcademicAccount>()
    private var waitForExam: suspend () -> Unit = {}
    private var examCalls = 0
    private var remoteGrades = listOf(GradeTerm("学期", emptyList(), "17", "未更新"))

    private fun school(id: SchoolId) = SchoolSource(id, AcademicAdapter { account ->
        assertEquals(id, account.school)
        opened += id
        object : AcademicSource {
            override suspend fun exams(): List<ExamGroup> {
                examCalls++
                waitForExam()
                return listOf(ExamGroup(false, emptyList(), listOf(id.value)))
            }
            override suspend fun grades() = remoteGrades
            override suspend fun plan(): TrainingPlan = error("unexpected online read")
        }
    })
    private val schools = SchoolSources(school(a), school(b), SchoolSource(offline, AcademicAdapter()))
    private fun select(id: SchoolId) = assertTrue(schools.select(schools.state.value, id))
    private val host = AcademicSessions(
        accounts, modules, schools.project { it }, { login }, { "test" }, { changes },
    ) { account ->
        stores += account
        val label = account.school.value
        val grade = Grade(label, "80", true, "2", "3", emptyMap())
        val terms = if (account.school == a) listOf(GradeTerm("学期", listOf(grade), "17")) else null
        val plan = TrainingPlan(label, Credits("30", "10", "", "", emptyMap()), emptyList())
        AcademicStorage(Section(account), Section(account, terms), Section(account, plan))
    }

    @Test fun localOnlyReadsAndRefusedRequestsDoNotOpenTheAdapter() = runBlocking {
        val first = host.current()
        assertEquals(0, stores.size)
        assertSame(first.updates.plan, host.current().updates.plan)
        assertEquals(a.value, first.read { plan.cached()!!.data.title })
        val denied = runCatching { first.read { exams.load(onlineAllowed = { false }) {} } }
        assertTrue(denied.exceptionOrNull() is CancellationException)
        assertTrue(opened.isEmpty())
        select(offline)
        assertEquals(offline.value, host.current().read { plan.refresh()!!.data.title })
        assertTrue(opened.isEmpty())
        assertEquals(listOf(a, offline), stores.map { it.school })
        accounts.rotate(0L) {}
        Unit
    }

    @Test fun failedSameNumberSemesterOnlyUsesTheCurrentSchoolsLocalGrade() = runBlocking {
        val first = host.current()
        val retained = first.read { grades.refresh()!!.data.single() }
        assertEquals(a.value, retained.entries.single().title)
        assertNotNull(retained.problem)
        select(b)
        val next = host.current()
        assertNotSame(first.updates.grades, next.updates.grades)
        val missing = next.read { grades.refresh()!!.data.single() }
        assertTrue(missing.entries.isEmpty())
        assertNotNull(missing.problem)
        select(a)
        val last = host.current()
        assertFalse(first.current())
        assertSame(first.updates.grades, last.updates.grades)
        assertEquals(a.value, last.read { grades.cached()!!.data.single().entries.single().title })
        assertEquals(listOf(a, b), opened)
        assertEquals(listOf(a, b, a), stores.map { it.school })
        accounts.rotate(0L) {}
        Unit
    }

    @Test fun invalidSemesterKeysNeverReachTheUiOrReplaceTheReadableSnapshot() = runBlocking {
        val window = host.current()
        val first = window.read { grades.cached()!! }
        val second = host.current()
        for (ids in listOf(listOf("17", "17"), listOf("bad"), (0..128).map(Int::toString))) {
            remoteGrades = ids.map { GradeTerm("学期", emptyList(), it) }
            val failure = runCatching { window.read { grades.refresh() } }.exceptionOrNull()
            assertTrue(failure is AcademicError)
            assertSame(first, second.read { grades.cached() })
        }
        remoteGrades = listOf(GradeTerm("同名", emptyList(), "17"), GradeTerm("同名", emptyList(), "18"))
        assertEquals(2, second.read { grades.refresh()!!.data.size })
        accounts.rotate(0L) {}
        Unit
    }

    @Test fun twoWindowsShareCallsUntilTheVisitIsRevoked() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val joined = CompletableDeferred<Unit>()
        waitForExam = { entered.complete(Unit); awaitCancellation() }
        val first = host.current()
        val second = host.current()
        val pending = launch { first.read { exams.refresh() } }
        withTimeout(5_000) { entered.await() }
        val other = launch {
            second.read {
                joined.complete(Unit)
                exams.refresh()
            }
        }
        withTimeout(5_000) { joined.await() }
        assertEquals(1, examCalls)
        assertEquals(1, stores.size)
        val old = stores.single()
        select(b)
        select(a)
        assertThrows(CancellationException::class.java) { old.commit(EmptyCoroutineContext) { fail() } }
        withTimeout(5_000) { joinAll(pending, other) }
        assertTrue(pending.isCancelled && other.isCancelled)
        assertFalse(first.current() || second.current())
        waitForExam = {}
        assertEquals(a.value, host.current().read { exams.refresh()!!.data.single().notes.single() })
        assertEquals(listOf(a, a), opened)
        accounts.rotate(0L) {}
        Unit
    }

    @Test fun aWindowWithoutAnyModelCannotAdoptANewerLoginActivationOrVisit() = runBlocking {
        // Capture exactly what the window factory holds. Do not resolve the service until after the change.
        val visit = schools.state.value
        val generation = accounts.generation
        val activation = modules.current.activation(Builtin.Academic)
        accounts.rotate(generation) {} // Same login name, new account lifetime.
        assertFalse(host.current().boundTo(visit, generation, activation))
        assertTrue(host.current().boundTo(visit, accounts.generation, activation))
        assertTrue(modules.setEnabled(Builtin.Academic, false, modules.current))
        assertTrue(modules.setEnabled(Builtin.Academic, true, modules.current))
        val active = modules.current.activation(Builtin.Academic)
        assertFalse(host.current().boundTo(visit, accounts.generation, activation))
        assertTrue(host.current().boundTo(visit, accounts.generation, active))
        select(b)
        select(a)
        assertFalse(host.current().boundTo(visit, accounts.generation, active))
        assertTrue(stores.isEmpty() && opened.isEmpty())
    }

    @Test fun deferredWindowCannotBindToTheNextSchoolLoginOrActivation() = runBlocking {
        val window = host.current()
        select(b)
        val beforeLogout = host.current()
        accounts.rotate(0L) { login = "next" }
        val beforeDisable = host.current()
        assertTrue(modules.setEnabled(Builtin.Academic, false, modules.current))
        val disabled = host.current()
        assertTrue(modules.setEnabled(Builtin.Academic, true, modules.current))
        for (stale in listOf(window, beforeLogout, beforeDisable, disabled)) {
            assertFalse(stale.current())
            val result = runCatching { stale.read { plan.refresh() } }
            assertTrue(result.exceptionOrNull() is CancellationException)
        }
        assertTrue(stores.isEmpty() && opened.isEmpty())
        val current = host.current()
        assertEquals(b.value, current.read { plan.cached()!!.data.title })
        assertEquals("next", stores.single().owner)
        assertNotSame(beforeLogout.updates.plan, current.updates.plan)
        accounts.rotate(1L) {}
        Unit
    }
}
