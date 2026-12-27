package com.sh1roko.sdjupocket.data.session

import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.modules.ModuleStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleWorkTest {
    @Test fun queuedPublicationCannotReenterAfterRestart() = runBlocking {
        val store = ModuleStore(ModuleSnapshot(), {})
        val accounts = AccountLifetime()
        val first = AccountOperation(accounts, store, Builtin.Card)
        var writes = 0
        store.setEnabled(Builtin.Clock, false, store.current)
        first.commit(coroutineContext) { writes++ }
        store.setEnabled(Builtin.Card, false, store.current)
        store.setEnabled(Builtin.Card, true, store.current)
        val failure = runCatching { first.commit(coroutineContext) { writes++ } }.exceptionOrNull()
        assertTrue(failure is kotlinx.coroutines.CancellationException)
        assertEquals(1, writes)
    }

    @Test fun stoppingOneModuleCancelsOnlyItsOwnAccountWork() = runBlocking {
        val store = ModuleStore(ModuleSnapshot(), {})
        val accounts = AccountLifetime()
        val scope = accounts.scope(accounts.generation)
        val started = CompletableDeferred<Unit>()
        val request = scope.async<Unit>(start = CoroutineStart.LAZY) {
            started.complete(Unit)
            awaitCancellation()
        }
        request.startFor(store, Builtin.Electricity)
        val card = scope.launchFor(store, Builtin.Card) { awaitCancellation() }
        started.await()
        assertTrue(store.setEnabled(Builtin.Electricity, false, store.current))
        request.join()
        assertTrue(request.isCancelled)
        assertTrue(card.isActive)
        assertEquals(0L, accounts.generation)
        var calls = 0
        val blocked = scope.launchFor(store, Builtin.Electricity) { calls++ }
        blocked.join()
        assertTrue(blocked.isCancelled)
        assertTrue(store.setEnabled(Builtin.Electricity, true, store.current))
        scope.launchFor(store, Builtin.Electricity) { calls++ }.join()
        assertEquals(1, calls)
        accounts.rotate(0L) {}
        card.join()
        assertTrue(card.isCancelled)
    }

    @Test fun dataWorkSurvivesClosingTheScheduleScreenButNotDisablingData() = runBlocking {
        val store = ModuleStore(ModuleSnapshot(), {})
        val rules = launchFor(store, Builtin.ScheduleData) { awaitCancellation() }
        assertTrue(store.setEnabled(Builtin.ScheduleView, false, store.current))
        assertFalse(rules.isCancelled)
        assertTrue(store.setEnabled(Builtin.ScheduleData, false, store.current))
        rules.join()
        assertTrue(rules.isCancelled)
    }
}
