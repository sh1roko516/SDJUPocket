package com.sh1roko.sdjupocket.ui.viewmodel

import com.sh1roko.sdjupocket.contracts.academic.AcademicError
import com.sh1roko.sdjupocket.contracts.academic.AcademicOrigin
import com.sh1roko.sdjupocket.contracts.academic.AcademicSnapshot
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class AcademicColumnTest {
    private class Window(private val scope: CoroutineScope) {
        var active = true
        val changes = MutableStateFlow(0L)
        var subscriptions = 0
        var cached: AcademicSnapshot<String>? = null
        var local = 0
        var online = 0
        var beforeNetwork: suspend () -> Unit = {}
        var network: suspend () -> AcademicSnapshot<String> = {
            AcademicSnapshot("updated", System.currentTimeMillis(), AcademicOrigin.SYNCED)
        }
        val column = AcademicColumn<String>(
            current = { active },
            revisions = { subscriptions++; changes },
            launch = { scope.launch(start = CoroutineStart.UNDISPATCHED, block = it) },
            read = { _, localOnly, allowed, publish ->
                if (localOnly) {
                    local++
                    cached
                } else {
                    cached?.let(publish)
                    beforeNetwork()
                    if (!allowed()) throw CancellationException()
                    online++
                    network()
                }
            },
        )
        fun show(automatic: Boolean = true, allowed: (() -> Boolean)? = null) =
            scope.launch(start = CoroutineStart.UNDISPATCHED) { column.observe(automatic, allowed) }
        suspend fun waitFor(text: String) {
            withTimeout(3_000) { column.state.first { !it.loading && it.data == text } }
        }
    }

    @Test fun onlyDemandedColumnsStartAndASecondCardDoesNotRetryAnotherSectionsFailure() = runBlocking {
        val exams = Window(this)
        val plan = Window(this)
        val grades = Window(this)
        plan.network = { throw AcademicError("测试断网") }
        val planCard = plan.show()
        val examCard = exams.show()
        val otherCard = exams.show()
        val extension = exams.show(automatic = false)
        assertEquals("测试断网", plan.column.state.value.error)
        assertEquals(1, exams.online)
        assertEquals(1, plan.online)
        assertEquals(0, grades.subscriptions)
        assertEquals(0, grades.online)
        plan.column.refresh()
        assertEquals(2, plan.online)
        listOf(planCard, examCard, otherCard, extension).forEach { it.cancelAndJoin() }
    }

    @Test fun duplicatesAndManualRefreshShareOneInFlightLoadAndKeepTheCacheOnFailure() = runBlocking {
        val win = Window(this)
        val gate = CompletableDeferred<Unit>()
        win.cached = AcademicSnapshot("old", 1000)
        win.network = { gate.await(); throw IOException("private") }
        val first = win.show()
        val second = win.show()
        win.column.refresh()
        first.cancelAndJoin()
        val interim = win.column.state.value
        assertTrue(interim.loading)
        assertEquals("old", interim.data)
        assertNotNull(interim.updated)
        gate.complete(Unit)
        win.waitFor("old")
        assertEquals("无法连接教务系统，请检查网络后重试", win.column.state.value.error)
        assertEquals(interim.updated, win.column.state.value.updated)
        assertEquals(1, win.online)
        second.cancelAndJoin()
    }

    @Test fun externalRestoreRefreshesOnlyFromLocalEvenIfOldCallIgnoresCancellation() = runBlocking {
        val win = Window(this)
        val gate = CompletableDeferred<Unit>()
        val released = CompletableDeferred<Unit>()
        win.network = {
            withContext(NonCancellable) { gate.await() }
            released.complete(Unit)
            AcademicSnapshot("old reply", 5000)
        }
        val one = win.show()
        val two = win.show()
        win.cached = AcademicSnapshot("restored", 4000)
        win.changes.value++
        win.waitFor("restored")
        gate.complete(Unit)
        withTimeout(3_000) { released.await() }
        one.cancelAndJoin()
        two.cancelAndJoin()
        assertEquals("restored", win.column.state.value.data)
        assertEquals(1, win.local)
        assertEquals(1, win.online)
        assertEquals(4000L, win.column.state.value.fetchedAt)
    }

    @Test fun returningToAnOffscreenCardObservesRestoresWithoutRepeatingLogin() = runBlocking {
        val win = Window(this)
        win.show().cancelAndJoin()
        win.cached = AcademicSnapshot("restored", 1000)
        win.changes.value++
        assertEquals(0, win.local)
        val again = win.show(automatic = false)
        win.waitFor("restored")
        assertEquals(1, win.local)
        assertEquals(1, win.online)
        again.cancelAndJoin()
    }

    @Test fun offscreenManualRefreshEndsWhenSupersededWithoutAnObserver() = runBlocking {
        val win = Window(this)
        val gate = CompletableDeferred<Unit>()
        win.network = { gate.await(); AcademicSnapshot("obsolete", 200) }
        win.column.refresh()
        assertTrue(win.column.state.value.loading)
        win.cached = AcademicSnapshot("restored", 100)
        win.changes.value++
        gate.complete(Unit)
        withTimeout(3_000) { win.column.state.first { !it.loading } }
        assertNull(win.column.state.value.data)
        val card = win.show(automatic = false)
        win.waitFor("restored")
        card.cancelAndJoin()
        assertEquals(1, win.online)
        assertEquals(1, win.local)
    }

    @Test fun manualOffscreenGrantMustStillBeValidAfterDiskRead() = runBlocking {
        val win = Window(this)
        val gate = CompletableDeferred<Unit>()
        win.beforeNetwork = { gate.await() }
        var allowed = true
        win.column.refreshIf { allowed }
        allowed = false
        gate.complete(Unit)
        withTimeout(3_000) { win.column.state.first { !it.loading } }
        assertEquals(0, win.online)
        assertNull(win.column.state.value.error)
        win.column.refreshIf { allowed }
        assertFalse(win.column.state.value.loading)
    }

    @Test fun losingLastProjectionCancelsAndSubsequentVisibilityCanRestart() = runBlocking {
        val win = Window(this)
        val gate = CompletableDeferred<Unit>()
        win.beforeNetwork = { gate.await() }
        val plugin = win.show { true }
        plugin.cancelAndJoin()
        assertFalse(win.column.state.value.loading)
        assertEquals(0, win.online)
        gate.complete(Unit)
        val again = win.show(automatic = false) { true }
        win.waitFor("updated")
        assertEquals(1, win.online)
        again.cancelAndJoin()
    }

    @Test fun alreadyVisibleNativeCardKeepsManualRetryAliveAcrossUnrelatedCatalogChange() = runBlocking {
        val win = Window(this)
        win.network = { throw IOException() }
        val native = win.show()
        assertNotNull(win.column.state.value.error)
        val gate = CompletableDeferred<Unit>()
        win.beforeNetwork = { gate.await() }
        win.network = { AcademicSnapshot("recovered", 500) }
        var clickIsCurrent = true
        win.column.refreshIf { clickIsCurrent }
        clickIsCurrent = false
        gate.complete(Unit)
        withTimeout(3_000) { win.column.state.first { !it.loading } }
        assertEquals("recovered", win.column.state.value.data)
        assertEquals(2, win.online)
        native.cancelAndJoin()
    }

    @Test fun anInterruptedProjectionCanResumeWithAReplacementGrantButFailuresAreNotRetried() = runBlocking {
        val win = Window(this)
        val gate = CompletableDeferred<Unit>()
        win.beforeNetwork = { gate.await() }
        var granted = true
        val old = win.show { granted }
        granted = false
        gate.complete(Unit)
        withTimeout(3_000) { win.column.recheck.first { it > 0 } }
        old.cancelAndJoin()
        assertEquals(0, win.online)
        win.network = { throw AcademicError("expired") }
        win.show(automatic = false) { true }.cancelAndJoin()
        assertEquals("expired", win.column.state.value.error)
        win.show(automatic = false) { true }.cancelAndJoin()
        assertEquals(1, win.online)
        assertEquals(1L, win.column.recheck.value)
    }

    @Test fun newConsumerCanAdoptTheSamePendingRead() = runBlocking {
        for (builtin in listOf(true, false)) {
            val win = Window(this)
            val gate = CompletableDeferred<Unit>()
            win.beforeNetwork = { gate.await() }
            var granted = true
            val first = win.show { granted }
            val second = if (builtin) win.show() else win.show { true }
            granted = false
            first.cancelAndJoin()
            assertTrue(win.column.state.value.loading)
            gate.complete(Unit)
            win.waitFor("updated")
            assertEquals(1, win.online)
            second.cancelAndJoin()
        }
    }

    @Test fun invalidBindingDropsLateReplyAndCannotStartAnotherRead() = runBlocking {
        val win = Window(this)
        val gate = CompletableDeferred<Unit>()
        win.network = { gate.await(); AcademicSnapshot("late", 42) }
        val card = win.show()
        win.active = false
        gate.complete(Unit)
        win.changes.value++
        win.column.refresh()
        card.cancelAndJoin()
        assertNull(win.column.state.value.data)
        assertEquals(1, win.online)
        assertEquals(0, win.local)
    }

    @Test fun cancellationAllowsRetryAndAnUnsavedResultDoesNotSilentlyLookPersisted() = runBlocking {
        val win = Window(this)
        win.network = { throw CancellationException() }
        win.column.refresh()
        assertFalse(win.column.state.value.loading)
        assertNull(win.column.state.value.error)
        win.network = { AcademicSnapshot("temporary", 3000, AcademicOrigin.UNSAVED) }
        win.column.refresh()
        assertEquals("temporary", win.column.state.value.data)
        assertTrue(win.column.state.value.error?.contains("未能保存") == true)
        assertEquals(2, win.online)
    }
}
