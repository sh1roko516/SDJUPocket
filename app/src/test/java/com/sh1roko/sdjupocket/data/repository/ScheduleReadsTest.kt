package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ScheduleReadsTest {
    @Test fun aBlockedLocalSelectionCannotBeCombinedWithARestoredDocument() = runBlocking {
        val term = AcademicTerm(2026, 1)
        val changes = MutableStateFlow(ScheduleRevisions.start())
        val reading = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var choice = "ICS"
        var document = "first"
        var reads = 0
        val result = async {
            changes.readTerm(term) {
                val previous = choice
                reads++
                reading.complete(Unit)
                release.await()
                previous to document
            }
        }
        reading.await()
        choice = "manual"
        document = "second"
        changes.value = changes.value.record(setOf(term.key), restored = true)
        release.complete(Unit)
        assertEquals("manual" to "second", result.await())
        assertEquals(2, reads)
    }

    @Test fun failuresRetryOnlyIfThatRowWasReplacedAndCancellationAlwaysWins() = runBlocking {
        val term = AcademicTerm(2026, 1)
        val changes = MutableStateFlow(ScheduleRevisions.start())
        var reads = 0
        assertEquals(2, changes.readTerm(term) {
            if (++reads == 1) {
                changes.value = changes.value.record(setOf(term.key))
                error("replaced")
            }
            reads
        })
        for (failure in listOf(IllegalArgumentException("same row"), CancellationException("stop"))) {
            val rejected = runCatching {
                changes.readTerm<Unit>(term) {
                    val updated = if (failure is CancellationException) term else AcademicTerm(2026, 2)
                    changes.value = changes.value.record(setOf(updated.key))
                    check(++reads <= 4)
                    throw failure
                }
            }
            assertSame(failure, rejected.exceptionOrNull())
        }
        assertEquals(4, reads)
    }

    @Test fun keepTwoTermsAndEvictOnlyTheLeastRecentlyUsedVersion() {
        val cache = ScheduleReads<Pair<String, Long>, String>(2)
        fun get(term: String, version: Long) = cache.get(term to version) { "$term-$version" }
        assertEquals("spring-0", get("spring", 0))
        assertEquals("autumn-0", get("autumn", 0))
        assertEquals("spring-0", cache.get("spring" to 0L) { error("spring reloaded") })
        assertEquals("autumn-2", get("autumn", 2))
        assertEquals("spring-0", cache.get("spring" to 0L) { error("spring evicted") })
        assertEquals("reloaded", cache.get("autumn" to 0L) { "reloaded" })
    }

    @Test fun missingRowsAndCorruptRulesAreRetryable() {
        val cache = ScheduleReads<Long, List<String>?>(1)
        assertNull(cache.get(12) { null })
        assertThrows(IllegalStateException::class.java) { cache.get(12) { error("closed") } }
        assertEquals(emptyList<String>(), cache.get(12) { emptyList() })
        assertEquals(emptyList<String>(), cache.get(12) { error("empty success reloaded") })
        assertEquals(listOf("new"), cache.get(13) { listOf("new") })
    }

    @Test fun concurrentReadersJoinWithoutBlockingANewerRevision() {
        val cache = ScheduleReads<String, String>(2)
        val first = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val calls = AtomicInteger()
        val pool = Executors.newFixedThreadPool(4)
        try {
            val blocked = pool.submit<String> {
                cache.get("A") {
                    calls.incrementAndGet()
                    first.countDown()
                    check(resume.await(5, TimeUnit.SECONDS))
                    "old"
                }
            }
            assertTrue(first.await(5, TimeUnit.SECONDS))
            val same = pool.submit<String> { cache.get("A") { calls.incrementAndGet(); "duplicate" } }
            val newer = pool.submit<String> { cache.get("B") { "new" } }
            assertEquals("new", newer.get(4, TimeUnit.SECONDS))
            resume.countDown()
            assertEquals("old", blocked.get(5, TimeUnit.SECONDS))
            assertEquals("old", same.get(5, TimeUnit.SECONDS))
            assertEquals(1, calls.get())
        } finally {
            resume.countDown()
            pool.shutdownNow()
        }
    }
}
