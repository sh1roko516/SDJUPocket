package com.sh1roko.sdjupocket.data.repository

import java.io.IOException
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ElecHistoryBackfillTest {

    private val today = LocalDate.of(2026, 12, 5)

    /** 用内存里的月份数据代替接口；[saved] 是持久化的游标 */
    private class Rig(
        val months: Map<YearMonth, List<String>>,
        initial: ElecHistoryCursor? = null,
        val failures: Set<YearMonth> = emptySet(),
    ) {
        var saved = initial
        val fetched = mutableListOf<YearMonth>()
        val delivered = mutableListOf<YearMonth>()
        private val backfill = ElecHistoryBackfill<String>(
            today = { LocalDate.of(2026, 12, 5) },
            loadCursor = { saved },
            saveCursor = { saved = it },
            fetchMonth = { month ->
                fetched += month
                if (month in failures) throw IOException("网络错误")
                months[month].orEmpty()
            },
        )

        fun run(): ElecHistoryBackfill.Outcome = runBlocking {
            backfill.run { month, points -> if (points.isNotEmpty()) delivered += month }
        }
    }

    private fun month(value: String) = YearMonth.parse(value)

    @Test
    fun startsAfterTheRecentMonthsAndIncludesSeptemberButNeverAugust() {
        val rig = Rig(
            mapOf(
                month("2026-09") to listOf("a"),
                month("2026-08") to listOf("b"),
                month("2026-07") to listOf("c"),
            ),
        )

        assertEquals(ElecHistoryBackfill.Outcome.COMPLETE, rig.run())

        assertEquals(listOf(month("2026-09")), rig.fetched)
        assertEquals(listOf(month("2026-09")), rig.delivered)
        assertTrue(rig.saved!!.done)
    }

    @Test
    fun resumesFromTheSavedCursor() {
        val rig = Rig(
            emptyMap(),
            initial = ElecHistoryCursor(nextMonth = month("2026-11"), emptyStreak = 2),
        )

        assertEquals(ElecHistoryBackfill.Outcome.COMPLETE, rig.run())

        assertEquals(listOf("2026-11", "2026-10", "2026-09").map(::month), rig.fetched)
        assertTrue(rig.saved!!.done)
    }

    @Test
    fun emptyMonthsDoNotPreventReachingSeptember() {
        val rig = Rig(
            mapOf(month("2026-09") to listOf("a")),
            initial = ElecHistoryCursor(nextMonth = month("2027-01")),
        )

        rig.run()

        assertEquals(listOf("2027-01", "2026-12", "2026-11", "2026-10", "2026-09").map(::month), rig.fetched)
        assertEquals(listOf(month("2026-09")), rig.delivered)
    }

    @Test
    fun failureStopsThisRoundAndKeepsTheCursor() {
        val rig = Rig(
            mapOf(month("2026-10") to listOf("a")),
            initial = ElecHistoryCursor(month("2026-10")),
            failures = setOf(month("2026-09")),
        )

        assertEquals(ElecHistoryBackfill.Outcome.FAILED, rig.run())

        assertEquals(listOf("2026-10", "2026-09").map(::month), rig.fetched)
        assertEquals(ElecHistoryCursor(nextMonth = month("2026-09"), errors = 1, done = false), rig.saved)
    }

    @Test
    fun repeatedFailuresRemainRetryableWhenTheNetworkRecovers() {
        var rig = Rig(emptyMap(), failures = setOf(month("2026-09")))
        assertEquals(ElecHistoryBackfill.Outcome.FAILED, rig.run())
        assertFalse(rig.saved!!.done)

        rig = Rig(emptyMap(), initial = rig.saved, failures = setOf(month("2026-09")))
        assertEquals(ElecHistoryBackfill.Outcome.FAILED, rig.run())
        assertFalse(rig.saved!!.done)

        rig = Rig(emptyMap(), initial = rig.saved, failures = setOf(month("2026-09")))
        assertEquals(ElecHistoryBackfill.Outcome.FAILED, rig.run())
        assertFalse(rig.saved!!.done)
        assertEquals(3, rig.saved!!.errors)

        rig = Rig(mapOf(month("2026-09") to listOf("a")), initial = rig.saved)
        assertEquals(ElecHistoryBackfill.Outcome.COMPLETE, rig.run())
        assertEquals(month("2026-09"), rig.fetched.first())
        assertEquals(listOf(month("2026-09")), rig.delivered)
        assertTrue(rig.saved!!.done)
        assertEquals(0, rig.saved!!.errors)
    }

    @Test
    fun legacyErrorCompletionResumesAtSavedMonth() {
        val month = month("2026-09")
        val rig = Rig(
            mapOf(month to listOf("recovered")),
            initial = ElecHistoryCursor(nextMonth = month, errors = 3, done = true),
        )

        assertEquals(ElecHistoryBackfill.Outcome.COMPLETE, rig.run())
        assertEquals(month, rig.fetched.first())
        assertEquals(listOf(month), rig.delivered)
        assertTrue(rig.saved!!.done)
        assertEquals(0, rig.saved!!.errors)
    }

    @Test
    fun legacyEmptyStreakCompletionResumesAtSavedMonth() {
        val month = month("2026-09")
        val rig = Rig(
            mapOf(month to listOf("recovered")),
            initial = ElecHistoryCursor(nextMonth = month, emptyStreak = 4, done = true),
        )

        assertEquals(ElecHistoryBackfill.Outcome.COMPLETE, rig.run())
        assertEquals(listOf(month), rig.fetched)
        assertEquals(listOf(month), rig.delivered)
    }

    @Test
    fun finishedHistoryIsNotFetchedAgain() {
        val rig = Rig(mapOf(month("2026-09") to listOf("a")), initial = ElecHistoryCursor(month("2026-01"), done = true))

        assertEquals(ElecHistoryBackfill.Outcome.COMPLETE, rig.run())
        assertEquals(emptyList<YearMonth>(), rig.fetched)
    }

    @Test
    fun legacyActiveCursorBeforeSeptemberDoesNotFetch() {
        val august = month("2026-08")
        val rig = Rig(mapOf(august to listOf("a")), initial = ElecHistoryCursor(august))

        assertEquals(ElecHistoryBackfill.Outcome.COMPLETE, rig.run())
        assertEquals(emptyList<YearMonth>(), rig.fetched)
        assertTrue(rig.saved!!.done)
    }

    @Test
    fun cancelledRequestCannotConsumeThePendingMonthEvenForAnEmptyResponse() = runBlocking {
        for (response in listOf(emptyList(), listOf("reading"))) {
            var saved: ElecHistoryCursor? = null
            val backfill = ElecHistoryBackfill(
                today = { today },
                loadCursor = { saved },
                saveCursor = { saved = it },
                fetchMonth = {
                    currentCoroutineContext().cancel()
                    response
                },
            )
            val job = launch { backfill.run { _, _ -> error("Cancelled data must not be written") } }
            job.join()
            assertTrue(job.isCancelled)
            assertEquals(ElecHistoryCursor(month("2026-09")), saved)
        }
    }

    @Test
    fun cancellationIsNotSwallowed() {
        val backfill = ElecHistoryBackfill<String>(
            today = { today },
            loadCursor = { null },
            saveCursor = {},
            fetchMonth = { throw CancellationException("取消") },
        )

        assertThrows(CancellationException::class.java) {
            runBlocking { backfill.run { _, _ -> } }
        }
    }
}
