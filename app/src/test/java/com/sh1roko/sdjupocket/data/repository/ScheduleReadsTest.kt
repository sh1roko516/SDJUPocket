package com.sh1roko.sdjupocket.data.repository

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class ScheduleReadsTest {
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
