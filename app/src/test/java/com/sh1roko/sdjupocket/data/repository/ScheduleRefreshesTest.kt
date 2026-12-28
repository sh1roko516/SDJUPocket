package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ScheduleRefreshesTest {
    private val memory = ScheduleMemory()
    private val entry = memory.entry("A", "first")
    private val result = ScheduleLoadResult(ScheduleIndex.Empty, 20, fromCache = false)

    @Test fun sharedUntilLastReaderLeavesAndOtherTermsStayIndependent() = runBlocking {
        val requests = ScheduleRefreshes(this)
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var calls = 0
        fun refresh(key: ScheduleMemory.Entry) = async(start = CoroutineStart.UNDISPATCHED) {
            requests.load(key) {
                calls++
                if (key === entry) {
                    started.complete(Unit)
                    finish.await()
                }
                result
            }
        }

        withTimeout(5_000) {
            val first = refresh(entry)
            started.await()
            val next = refresh(entry)
            first.cancelAndJoin()
            assertSame(result, refresh(memory.entry("A", "second")).await())
            assertSame(result, refresh(memory.entry("B", "first")).await())
            finish.complete(Unit)
            assertSame(result, next.await())
            assertEquals(3, calls)
            assertSame(result, refresh(entry).await())
            assertEquals(4, calls)
        }
    }

    @Test fun leavingLastReaderAbortsTransportAndAllowsImmediateRetry() = runBlocking {
        val requests = ScheduleRefreshes(this)
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        withTimeout(5_000) {
            val request = launch {
                requests.load(entry) {
                    started.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled.complete(Unit)
                    }
                }
            }
            started.await()
            request.cancelAndJoin()
            cancelled.await()
            assertSame(result, requests.load(entry) { result })
        }
    }

    @Test fun restoringAnActiveTermStartsFreshWithoutWaitingForTheRetiredResponse() = runBlocking {
        val requests = ScheduleRefreshes(this)
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        withTimeout(5_000) {
            val pending = async {
                requests.load(entry) {
                    started.complete(Unit)
                    finish.await()
                    entry.publish(result) { fail("retired request wrote to disk") }
                }
            }
            started.await()
            memory.invalidate("A", setOf("first"))
            val replacement = memory.entry("A", "first")
            assertNull(requests.load(entry) { error("obsolete request was sent") })
            assertSame(result, requests.load(replacement) { result })
            finish.complete(Unit)
            assertNull(pending.await())
        }
    }

    @Test fun sourceChangeWakesAllReadersBeforeTheOldNetworkCallFinishes() = runBlocking {
        val requests = ScheduleRefreshes(this)
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        var revisions = ScheduleRevisions.Empty
        fun waiting() = async(start = CoroutineStart.UNDISPATCHED) {
            requests.load(entry) {
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            }
        }
        withTimeout(5_000) {
            val readers = listOf(waiting(), waiting())
            started.await()
            memory.invalidate("A", setOf("first")) { revisions = revisions.record(setOf("first")) }
            readers.awaitAll().forEach { assertNull(it) }
            assertEquals(1L, revisions.version)
            cancelled.await()
        }
    }

    @Test fun failureIsSharedAndDoesNotPoisonSubsequentRefreshes() = runBlocking {
        supervisorScope {
            val requests = ScheduleRefreshes(this)
            val failure = IllegalStateException("fixture")
            var calls = 0
            fun attempt() = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { requests.load(entry) { calls++; throw failure } }.exceptionOrNull()
            }
            val readers = listOf(attempt(), attempt())
            readers.awaitAll().forEach {
                assertTrue(it is IllegalStateException)
                assertEquals("fixture", it?.message)
            }
            assertEquals(1, calls)
            assertSame(result, requests.load(entry) { result })
        }
    }
}
