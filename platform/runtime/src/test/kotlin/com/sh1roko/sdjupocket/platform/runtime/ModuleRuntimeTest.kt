package com.sh1roko.sdjupocket.platform.runtime

import com.sh1roko.sdjupocket.platform.api.*
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ModuleRuntimeTest {
    private class Fatal : VirtualMachineError()

    private fun checkRuntime(
        vararg modules: PocketModule,
        startMs: Long = 3000,
        stopMs: Long = 1000,
        test: suspend ModuleRuntime.() -> Unit,
    ) = runBlocking {
        val runtime = ModuleRuntime(modules.toList(), startMs, stopMs)
        try {
            withTimeout(8000) { runtime.test() }
        } finally {
            runtime.app.close()
        }
    }

    @Test fun onlyRequestedClosureStartsAndDisablingRebindsOptionalConsumer() {
        val events = mutableListOf<String>()
        val a = module("test.a", listOf(title)) {
            session({ events += "-a" }) { events += "+a"; bind(title, "news") }
        }
        val b = module("test.b", listOf(reader), listOf(title.need())) {
            val value = it.required(title.need())
            session({ events += "-b" }) { events += "+b"; bind(reader, value) }
        }
        val c = module("test.c", listOf(view), optional = listOf(title.need())) {
            val value = it.optional(title.need())
            session({ events += "-c" }) { events += "+c"; bind(view, value ?: "fallback") }
        }
        checkRuntime(c, b, a) {
            assertTrue(events.isEmpty())
            assertEquals("news", app.service("test.b", reader))
            assertEquals(listOf("+a", "+b"), events)
            assertEquals("news", app.service("test.c", view))
            app.stop("test.b")
            assertEquals(ModuleState.RUNNING, app.state("test.a"))
            app.start("test.b")
            setEnabled("test.a", false)
            assertEquals(listOf("-c", "-b", "-a"), events.takeLast(3))
            assertTrue(runCatching { app.start("test.b") }.isFailure)
            assertEquals("fallback", app.service("test.c", view))
            setEnabled("test.a", true)
            assertEquals("news", app.service("test.c", view))
        }
    }

    @Test fun twentyWaitersShareOneStartAndCancellingOneDoesNotCancelOthers() {
        val starts = AtomicInteger()
        val stops = AtomicInteger()
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val a = module("test.a", listOf(title)) {
            starts.incrementAndGet()
            session({ stops.incrementAndGet() }) {
                entered.complete(Unit)
                gate.await()
                bind(title, "news")
            }
        }
        checkRuntime(a) {
            coroutineScope {
                val requests = List(20) { async(start = CoroutineStart.UNDISPATCHED) { app.service("test.a", title) } }
                entered.await()
                requests.first().cancelAndJoin()
                assertEquals(ModuleState.STARTING, app.state("test.a"))
                gate.complete(Unit)
                assertEquals(List(19) { "news" }, requests.drop(1).awaitAll())
            }
            assertEquals(1, starts.get())
            app.close()
            app.close()
            assertEquals(1, stops.get())
        }
    }

    @Test fun partialFailureIsAtomicAndRetryCreatesANewSession() {
        var tries = 0
        var cleaned = 0
        val a = module("test.a", listOf(title, reader)) {
            tries++
            session({ cleaned++ }) {
                bind(title, "never partial")
                if (tries > 1) bind(reader, "ok")
            }
        }
        val c = module("test.c", listOf(view), optional = listOf(title.need())) {
            val value = it.optional(title.need())
            session { bind(view, value ?: "fallback") }
        }
        checkRuntime(a, c) {
            assertEquals("fallback", app.service("test.c", view))
            assertTrue(runCatching { app.service("test.a", title) }.isFailure)
            assertEquals(ModuleState.FAILED, app.state("test.a"))
            assertEquals(1, tries)
            assertEquals(1, cleaned)
            app.stop("test.a")
            assertEquals("ok", app.service("test.a", reader))
            assertEquals("never partial", app.service("test.c", view))
            assertEquals(2, tries)
        }
        assertEquals(2, cleaned)
    }

    @Test fun disableDuringStartCannotPublishLateResults() {
        val entered = CompletableDeferred<Unit>()
        var stopped = 0
        val a = module("test.a", listOf(title)) {
            session({ stopped++ }) {
                if (!entered.isCompleted) {
                    entered.complete(Unit)
                    awaitCancellation()
                }
                bind(title, "new")
            }
        }
        checkRuntime(a) {
            coroutineScope {
                val pending = async { runCatching { app.service("test.a", title) } }
                entered.await()
                setEnabled("test.a", false)
                assertTrue(pending.await().isFailure)
            }
            assertEquals(1, stopped)
            assertTrue(runCatching { app.start("test.a") }.isFailure)
            setEnabled("test.a", true)
            assertEquals("new", app.service("test.a", title))
        }
    }

    @Test fun stopTimeoutQuarantinesSessionAndDoesNotBlockOthers() {
        val finished = CompletableDeferred<Unit>()
        val a = module("test.a", listOf(title)) {
            session({ try { awaitCancellation() } finally { finished.complete(Unit) } }) { bind(title, "x") }
        }
        val b = module("test.b", listOf(reader)) { session { bind(reader, "ok") } }
        checkRuntime(a, b, stopMs = 100) {
            app.start("test.a")
            app.stop("test.a")
            finished.await()
            assertEquals(ModuleState.QUARANTINED, app.state("test.a"))
            assertTrue(runCatching { app.start("test.a") }.isFailure)
            assertEquals("ok", app.service("test.b", reader))
        }
    }

    @Test fun startupTimeoutReleasesPartialResources() {
        var cleaned = 0
        val a = module("test.a") { session({ cleaned++ }) { awaitCancellation() } }
        checkRuntime(a, startMs = 100) {
            assertTrue(runCatching { app.start("test.a") }.exceptionOrNull() is TimeoutCancellationException)
            assertEquals(1, cleaned)
            assertEquals(ModuleState.FAILED, app.state("test.a"))
        }
    }

    @Test fun lateStarterRollsBackExactlyOnceAfterAppCloseReturns() {
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val stops = AtomicInteger()
        val a = module("test.a") {
            session({ stops.incrementAndGet() }) {
                entered.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) { gate.await() }
                }
            }
        }
        checkRuntime(a, stopMs = 250) {
            coroutineScope {
                val request = async { runCatching { app.start("test.a") } }
                try {
                    entered.await()
                    val closing = async { app.close() }
                    withTimeout(2000) { closing.await() }
                    assertEquals(0, stops.get())
                } finally {
                    gate.complete(Unit)
                }
                assertTrue(request.await().isFailure)
                assertEquals(1, stops.get())
            }
            app.close()
            assertEquals(1, stops.get())
        }
    }

    @Test fun scopeIdentityPreventsSharingAcrossAccountsOrInstances() {
        var count = 0
        val a = module("test.a", listOf(title), scope = Scope.ACCOUNT) {
            val label = "account-" + ++count
            session { bind(title, label) }
        }
        val b = module("test.b", listOf(reader), listOf(title.need()), scope = Scope.INSTANCE) {
            val value = it.required(title.need())
            session { bind(reader, value) }
        }
        checkRuntime(a, b) {
            assertTrue(runCatching { app.start("test.a") }.isFailure)
            val first = app.child()
            val firstPage = first.child()
            val sibling = first.child()
            val second = app.child()
            assertEquals("account-1", firstPage.service("test.b", reader))
            assertEquals(ModuleState.IDLE, sibling.state("test.b"))
            assertEquals("account-1", sibling.service("test.b", reader))
            assertEquals("account-2", second.service("test.a", title))
            firstPage.close()
            assertEquals(ModuleState.RUNNING, sibling.state("test.b"))
            first.close()
            assertTrue(runCatching { sibling.start("test.b") }.isFailure)
            assertEquals("account-2", second.service("test.a", title))
            assertEquals("account-3", app.child().service("test.a", title))
        }
    }

    @Test fun failureWhileRollingBackAStartPreservesTheOriginalErrorAndQuarantinesTheAddress() {
        val a = module("test.a", listOf(title)) {
            session({ error("cleanup failed") }) {
                bind(title, "partial")
                error("startup failed")
            }
        }
        checkRuntime(a) {
            val error = runCatching { app.service("test.a", title) }.exceptionOrNull()
            assertEquals("startup failed", error?.message)
            assertEquals(ModuleState.QUARANTINED, app.state("test.a"))
            setEnabled("test.a", false)
            setEnabled("test.a", true)
            assertTrue(runCatching { app.start("test.a") }.isFailure)
        }
    }

    @Test fun failedStopIsIsolatedAndDoesNotBlockNextAccount() {
        val a = module("test.a", listOf(title), scope = Scope.INSTANCE) {
            session({ error("cleanup failed") }) { bind(title, "ok") }
        }
        checkRuntime(a) {
            val first = app.child()
            val page = first.child()
            page.start("test.a")
            page.stop("test.a")
            assertEquals(ModuleState.QUARANTINED, page.state("test.a"))
            first.close()
            assertTrue(runCatching { page.start("test.a") }.isFailure)
            page.close()
            assertEquals("ok", app.child().child().service("test.a", title))
        }
    }

    @Test fun cleanupAssertionDoesNotStrandConsumersOrPoisonTheNextPlan() {
        val events = mutableListOf<String>()
        val a = module("test.a", listOf(title)) {
            session({ events += "-a" }) { bind(title, "ok") }
        }
        val b = module("test.b", requires = listOf(title.need())) {
            session({ events += "-b"; throw AssertionError("cleanup failed") }) {}
        }
        val other = module("test.other") { session({ events += "-other" }) {} }
        checkRuntime(a, b, other) {
            app.start("test.b")
            app.start("test.other")
            setEnabled("test.a", false)
            assertEquals(listOf("-b", "-a"), events)
            assertEquals(ModuleState.QUARANTINED, app.state("test.b"))
            assertEquals(ModuleState.IDLE, app.state("test.a"))
            app.close()
            assertEquals(listOf("-b", "-a", "-other"), events)
        }
    }

    @Test fun rollbackAssertionPreservesTheStartupFailure() {
        val a = module("test.a") { session({ throw AssertionError("cleanup failed") }) { error("startup failed") } }
        checkRuntime(a) {
            val error = runCatching { app.start("test.a") }.exceptionOrNull()
            assertEquals("startup failed", error?.message)
            assertEquals(ModuleState.QUARANTINED, app.state("test.a"))
        }
    }

    @Test fun optionalDependencyCanDegradeAfterAssertionButCannotHideFatalErrors() {
        val consumer = module("test.b", listOf(reader), optional = listOf(title.need())) {
            val value = it.optional(title.need())
            session { bind(reader, value ?: "fallback") }
        }
        val broken = module("test.a", listOf(title)) { session { throw AssertionError("startup failed") } }
        checkRuntime(broken, consumer) {
            assertEquals("fallback", app.service("test.b", reader))
            assertEquals(ModuleState.FAILED, app.state("test.a"))
        }
        val fatal = module("test.a", listOf(title)) { session { throw Fatal() } }
        checkRuntime(fatal, consumer) {
            assertTrue(runCatching { app.service("test.b", reader) }.exceptionOrNull() is Fatal)
        }
    }

    @Test fun fatalStopStillRetiresEveryOldAddressBeforePublishingTheNewPlan() {
        val events = mutableListOf<String>()
        val source = module("test.a", listOf(title)) {
            session({ events += "-a" }) { bind(title, "ok") }
        }
        val broken = module("test.b", requires = listOf(title.need())) {
            session({ events += "-b"; throw Fatal() }) {}
        }
        val other = module("test.other") { session({ events += "-other" }) {} }
        checkRuntime(source, broken, other) {
            app.start("test.b")
            app.start("test.other")
            assertTrue(runCatching { setEnabled("test.a", false) }.exceptionOrNull() is Fatal)
            assertEquals(listOf("-b", "-a"), events)
            assertEquals(listOf("test.other"), order)
            assertEquals(ModuleState.QUARANTINED, app.state("test.b"))
            assertEquals(ModuleState.IDLE, app.state("test.a"))
            app.close()
            assertEquals(listOf("-b", "-a", "-other"), events)
        }
    }

    @Test fun fatalRollbackQuarantinesInsteadOfLeavingAStartingSlot() {
        val stops = AtomicInteger()
        val broken = module("test.a") {
            session({ stops.incrementAndGet(); throw Fatal() }) { error("startup failed") }
        }
        checkRuntime(broken) {
            assertTrue(runCatching { app.start("test.a") }.exceptionOrNull() is Fatal)
            assertEquals(ModuleState.QUARANTINED, app.state("test.a"))
            assertTrue(runCatching { app.start("test.a") }.exceptionOrNull() is IllegalStateException)
            app.close()
            assertEquals(1, stops.get())
        }
    }

    @Test fun replacingAnAmbiguousProviderNeverUsesThePreviousService() {
        val a = module("test.a", listOf(title)) { session { bind(title, "first") } }
        val other = module("test.other", listOf(title)) { session { bind(title, "second") } }
        val b = module("test.b", listOf(reader), listOf(title.need())) {
            val text = it.required(title.need())
            session { bind(reader, text) }
        }
        checkRuntime(a, b, other) {
            assertEquals(Problem.AMBIGUOUS, diagnostics.single().problem)
            setEnabled("test.other", false)
            assertEquals("first", app.service("test.b", reader))
            setEnabled("test.other", true)
            assertTrue(runCatching { app.start("test.b") }.isFailure)
            setEnabled("test.a", false)
            assertEquals("second", app.service("test.b", reader))
        }
    }

    @Test fun stoppingRefusesNewRequestsWhileUnrelatedModulesCanStart() {
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val a = module("test.a") { session({ entered.complete(Unit); gate.await() }) {} }
        val b = module("test.b") { session {} }
        checkRuntime(a, b, stopMs = 3000) {
            app.start("test.a")
            coroutineScope {
                val stopping = launch { app.stop("test.a") }
                entered.await()
                try {
                    assertEquals(ModuleState.STOPPING, app.state("test.a"))
                    assertTrue(runCatching { app.start("test.a") }.isFailure)
                    app.start("test.b")
                } finally {
                    gate.complete(Unit)
                }
                stopping.join()
            }
            assertEquals(ModuleState.IDLE, app.state("test.a"))
        }
    }

    @Test fun inputsAndOutputsRejectUndeclaredDuplicateAndLateUse() {
        lateinit var heldInput: Inputs
        lateinit var heldOutput: Outputs
        val a = module("test.a", listOf(title), optional = listOf(reader.need())) {
            assertNull(it.optional(reader.need()))
            assertTrue(runCatching { it.optional(view.need()) }.isFailure)
            heldInput = it
            session {
                heldOutput = this
                assertTrue(runCatching { bind(reader, "extra") }.isFailure)
                @Suppress("UNCHECKED_CAST")
                assertTrue(runCatching { bind(title as Offer<Any>, 1) }.isFailure)
                bind(title, "one")
                assertTrue(runCatching { bind(title, "duplicate") }.isFailure)
            }
        }
        checkRuntime(a) {
            assertEquals("one", app.service("test.a", title))
            assertTrue(runCatching { heldInput.optional(reader.need()) }.isFailure)
            assertTrue(runCatching { heldOutput.bind(title, "late") }.isFailure)
        }
    }
}
