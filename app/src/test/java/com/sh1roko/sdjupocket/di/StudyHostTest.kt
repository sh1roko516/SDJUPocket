package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.contracts.study.*
import com.sh1roko.sdjupocket.data.session.AccountLifetime
import com.sh1roko.sdjupocket.features.study.StudyCapabilities
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.platform.runtime.Problem
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class StudyHostTest {
    private val source = StudySource { error("local reads must not create a web client") }

    @Test fun optionalReminderStoreCanBeOmitted() = runBlocking {
        val runtime = studyRuntime(source)
        try {
            val missing = runtime.diagnostics.single()
            assertEquals(Problem.MISSING, missing.problem)
            assertTrue(missing.optional)
            assertEquals(StudyCapabilities.reminderNeed, missing.need)
            val service = runtime.app.child().service(Builtin.Study.id, StudyCapabilities.reader)
            assertNull(service.deadlines(5L))
        } finally {
            runtime.app.close()
        }
    }

    @Test fun relinkingWithinOneCampusLoginCancelsOldReadsAndDropsTheGraph() = runBlocking {
        val accounts = AccountLifetime()
        val modules = ModuleStore(ModuleSnapshot(), {})
        val identity = MutableStateFlow(0L)
        val entered = CompletableDeferred<Unit>()
        val readers = AccountServices(accounts, modules, Builtin.Study, StudyCapabilities.reader, identity) {
            val opening = identity.value
            studyRuntime(source, object : StudyReminderStore {
                override suspend fun begin() = null
                override suspend fun read(now: Long): List<StudyDeadline> {
                    if (opening == 0L) {
                        entered.complete(Unit)
                        awaitCancellation()
                    }
                    return listOf(StudyDeadline("new", now + 1))
                }
            })
        }
        val previous = readers.current()
        val old = launch { previous.read { deadlines(10L) } }
        withTimeout(5_000) { entered.await() }
        identity.value++
        assertFalse(previous.current())
        val next = readers.current()
        assertEquals("new", next.read { deadlines(10L)!!.single().key })
        withTimeout(5_000) { old.join() }
        assertTrue(old.isCancelled)
        assertTrue(runCatching { previous.read { deadlines(10L) } }.exceptionOrNull() is CancellationException)
        assertEquals(0L, accounts.generation)
        accounts.rotate(0L) {}
        Unit
    }
}
