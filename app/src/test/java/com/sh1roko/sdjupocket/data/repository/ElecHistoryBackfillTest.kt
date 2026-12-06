package com.sh1roko.sdjupocket.data.repository

import java.io.IOException
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CancellationException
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
    fun startsAfterTheRecentMonthsAndStopsAfterConsecutiveEmptyMonths() {
        val rig = Rig(
            mapOf(
                month("2026-09") to listOf("a"),
                month("2026-08") to listOf("b"),
                month("2026-07") to listOf("c"),
            ),
        )

        assertEquals(ElecHistoryBackfill.Outcome.COMPLETE, rig.run())

        // 最近 3 个月（10~12 月）每次拉取都带，补全从 9 月开始；连续 4 个空月后结束
        assertEquals(
            listOf("2026-09", "2026-08", "2026-07", "2026-06", "2026-05", "2026-04", "2026-03").map(::month),
            rig.fetched,
        )
        assertEquals(listOf("2026-09", "2026-08", "2026-07").map(::month), rig.delivered)
        assertTrue(rig.saved!!.done)
    }

    @Test
    fun resumesFromTheSavedCursor() {
        val rig = Rig(
            emptyMap(),
            initial = ElecHistoryCursor(nextMonth = month("2026-05"), emptyStreak = 2),
        )

        assertEquals(ElecHistoryBackfill.Outcome.COMPLETE, rig.run())

        // 之前已经连续空了 2 个月，再空 2 个月就到上限
        assertEquals(listOf("2026-05", "2026-04").map(::month), rig.fetched)
        assertTrue(rig.saved!!.done)
    }

    @Test
    fun emptyStreakRestartsWhenDataShowsUpAgain() {
        val rig = Rig(
            mapOf(
                month("2026-09") to listOf("a"),
                month("2026-07") to listOf("b"),
            ),
        )

        rig.run()

        // 9 月有数据，8 月空，7 月又有数据（断档），之后要重新数够 4 个空月
        assertEquals(
            listOf("2026-09", "2026-08", "2026-07", "2026-06", "2026-05", "2026-04", "2026-03").map(::month),
            rig.fetched,
        )
    }

    @Test
    fun failureStopsThisRoundAndKeepsTheCursor() {
        val rig = Rig(mapOf(month("2026-09") to listOf("a")), failures = setOf(month("2026-08")))

        assertEquals(ElecHistoryBackfill.Outcome.FAILED, rig.run())

        assertEquals(listOf("2026-09", "2026-08").map(::month), rig.fetched)
        // 出错的 8 月留在游标里，下次从它继续
        assertEquals(ElecHistoryCursor(nextMonth = month("2026-08"), errors = 1, done = false), rig.saved)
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
        val month = month("2026-05")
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
    fun finishedHistoryIsNotFetchedAgain() {
        val rig = Rig(mapOf(month("2026-09") to listOf("a")), initial = ElecHistoryCursor(month("2026-01"), done = true))

        assertEquals(ElecHistoryBackfill.Outcome.COMPLETE, rig.run())
        assertEquals(emptyList<YearMonth>(), rig.fetched)
    }

    @Test
    fun stopsWhenGoingBackFurtherThanTheLimit() {
        // 恰好 72 个月前还会取，所以这里从再往前一个月开始
        val rig = Rig(mapOf(month("2020-11") to listOf("a")), initial = ElecHistoryCursor(YearMonth.from(today.minusMonths(73))))

        assertEquals(ElecHistoryBackfill.Outcome.COMPLETE, rig.run())
        assertEquals(emptyList<YearMonth>(), rig.fetched)
        assertTrue(rig.saved!!.done)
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
