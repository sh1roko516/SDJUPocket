package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.features.card.CardHistoryCursor
import com.sh1roko.sdjupocket.features.card.CardHistoryBackfill
import java.io.IOException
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

class CardHistoryBackfillTest {

    @Test
    fun onlyGenuineCompletionSkipsScheduling() {
        assertFalse(CardHistoryCursor(errors = 3, done = true).isComplete)
        assertFalse(CardHistoryCursor(errors = 3, done = false).isComplete)
        assertTrue(CardHistoryCursor(errors = 2, done = true).isComplete)
        assertTrue(CardHistoryCursor(done = true).isComplete)
    }

    /** 服务端上的流水（最新在前）和本机已保存的集合 */
    private class Rig(serverRows: Int) {
        /** 服务端第 n 页（从 1 开始）的内容；默认按 [server] 切页 */
        var server: List<String> = (1..serverRows).map { "R$it" }
        var pageOverride: ((Int) -> List<String>?)? = null
        val stored = LinkedHashSet<String>()
        var saved: CardHistoryCursor? = null
        val fetched = mutableListOf<Int>()
        var failures: Set<Int> = emptySet()

        private val backfill = CardHistoryBackfill<String>(
            pageSize = 20,
            loadCursor = { saved },
            saveCursor = { saved = it },
            fetchPage = { page ->
                fetched += page
                if (page in failures) throw IOException("会话过期")
                pageOverride?.invoke(page) ?: server.drop((page - 1) * 20).take(20)
            },
            store = { rows -> rows.count { stored.add(it) } },
        )

        fun refresh() {
            val rows = server.take(40)
            val inserted = rows.count { stored.add(it) }
            saved = (saved ?: CardHistoryCursor()).afterRefresh(rows.size, inserted, 20)
        }

        fun run(maxPages: Int = Int.MAX_VALUE): CardHistoryBackfill.Outcome =
            runBlocking { backfill.run(maxPages) }
    }

    @Test
    fun fetchesEveryPageAfterTheFrontUntilAShortPage() {
        val rig = Rig(serverRows = 45)
        // 每次刷新已经取回最前面 40 条
        rig.refresh()

        assertEquals(CardHistoryBackfill.Outcome.COMPLETE, rig.run())

        // 第 3 页只有 5 条，不满一页，说明历史取完了
        assertEquals(listOf(3), rig.fetched)
        assertEquals(rig.server, rig.stored.toList())
        assertTrue(rig.saved!!.done)
    }

    @Test
    fun shortHistoryEndsOnTheFirstPage() {
        val rig = Rig(serverRows = 7)
        rig.stored.addAll(rig.server)

        assertEquals(CardHistoryBackfill.Outcome.COMPLETE, rig.run())

        assertEquals(listOf(1), rig.fetched)
        assertTrue(rig.saved!!.done)
    }

    @Test
    fun resumesAfterNewTransactionsShiftThePages() {
        val old = (1..100).map { "R$it" }
        val rig = Rig(serverRows = 100)
        rig.server = old
        // 第一轮只取到第 60 条就停了
        rig.refresh()
        assertEquals(CardHistoryBackfill.Outcome.LIMIT, rig.run(maxPages = 1))

        // 之后新产生 25 笔，插在最前面；一次刷新又存下了最前面 40 条
        val added = (1..25).map { "N$it" }
        rig.server = added + old
        rig.refresh()
        rig.fetched.clear()

        assertEquals(CardHistoryBackfill.Outcome.COMPLETE, rig.run())

        // 已保存 85 条 -> 从第 5 页接着取；新交易把旧页往后推了也不影响
        assertEquals(listOf(5, 6, 7), rig.fetched)
        assertEquals(rig.server.toSet(), rig.stored)
    }

    @Test
    fun largeGapReopensCompletedHistoryAndSurvivesInterruption() {
        val rig = Rig(serverRows = 85)
        rig.refresh()
        assertEquals(CardHistoryBackfill.Outcome.COMPLETE, rig.run())
        rig.server = (1..93).map { "new$it" } + rig.server
        rig.refresh()
        rig.failures = setOf(4)
        assertEquals(CardHistoryBackfill.Outcome.FAILED, rig.run())
        assertEquals(4, rig.saved!!.nextPage)
        rig.failures = emptySet()
        rig.refresh()
        assertEquals(CardHistoryBackfill.Outcome.COMPLETE, rig.run())
        assertEquals(rig.server.toSet(), rig.stored)
    }

    @Test
    fun existingPagesCannotHideAHoleInTheMiddle() {
        val rig = Rig(serverRows = 165)
        rig.stored.addAll(rig.server.take(120))
        rig.stored.addAll(rig.server.takeLast(5))
        rig.refresh()
        assertEquals(CardHistoryBackfill.Outcome.COMPLETE, rig.run())
        assertEquals(rig.server.toSet(), rig.stored)
    }

    @Test
    fun repeatedIdenticalPagesPauseWithoutClaimingCompletion() {
        val rig = Rig(serverRows = 1000)
        rig.server = (1..1000).map { "R$it" }
        // 服务端不管第几页都返回第 1 页
        rig.pageOverride = { rig.server.take(20) }
        rig.saved = CardHistoryCursor(nextPage = 2)
        rig.stored.addAll(rig.server.take(20))

        assertEquals(CardHistoryBackfill.Outcome.STALLED, rig.run())
        assertEquals(listOf(2, 3, 4), rig.fetched)
        assertFalse(rig.saved!!.done)
        assertEquals(2, rig.saved!!.nextPage)
    }

    @Test
    fun aFailedPageStopsTheRoundAndTheNextRoundContinues() {
        val rig = Rig(serverRows = 60)
        rig.refresh()
        rig.failures = setOf(3)

        assertEquals(CardHistoryBackfill.Outcome.FAILED, rig.run())
        assertEquals(CardHistoryCursor(errors = 1, nextPage = 3), rig.saved)
        assertEquals(40, rig.stored.size)

        rig.failures = emptySet()
        assertEquals(CardHistoryBackfill.Outcome.COMPLETE, rig.run())
        assertEquals(rig.server.toSet(), rig.stored)
        // 第二轮从第 3 页重试，取到第 4 页（空页）结束
        assertEquals(listOf(3, 3, 4), rig.fetched)
    }

    @Test
    fun retriesAfterRepeatedFailuresAndCompletesWhenServiceRecovers() {
        val rig = Rig(serverRows = 60)
        rig.refresh()
        rig.failures = setOf(3)

        repeat(4) {
            assertEquals(CardHistoryBackfill.Outcome.FAILED, rig.run())
            assertFalse(rig.saved!!.done)
        }
        assertEquals(3, rig.saved!!.errors)

        rig.failures = emptySet()
        assertEquals(CardHistoryBackfill.Outcome.COMPLETE, rig.run())
        assertEquals(rig.server.toSet(), rig.stored)
        assertEquals(CardHistoryCursor(done = true), rig.saved)
        assertEquals(listOf(3, 3, 3, 3, 3, 4), rig.fetched)
    }

    @Test
    fun legacyFailureMarkedCompleteIsReopened() {
        val rig = Rig(serverRows = 43)
        rig.refresh()
        rig.saved = CardHistoryCursor(errors = 3, done = true, nextPage = 3)

        assertEquals(CardHistoryBackfill.Outcome.COMPLETE, rig.run())
        assertEquals(listOf(3), rig.fetched)
        assertEquals(rig.server.toSet(), rig.stored)
        assertEquals(CardHistoryCursor(done = true), rig.saved)
    }

    @Test
    fun successfulShortPageClearsErrorsBeforeMarkingComplete() {
        val rig = Rig(serverRows = 7)
        rig.saved = CardHistoryCursor(errors = 3, done = false)

        assertEquals(CardHistoryBackfill.Outcome.COMPLETE, rig.run())
        assertTrue(rig.saved!!.done)
        assertEquals(0, rig.saved!!.errors)
        rig.fetched.clear()
        assertEquals(CardHistoryBackfill.Outcome.COMPLETE, rig.run())
        assertTrue(rig.fetched.isEmpty())
    }

    @Test
    fun finishedHistoryIsNotFetchedAgain() {
        val rig = Rig(serverRows = 20)
        rig.saved = CardHistoryCursor(errors = 2, done = true)

        assertEquals(CardHistoryBackfill.Outcome.COMPLETE, rig.run())
        assertEquals(emptyList<Int>(), rig.fetched)
    }

    @Test
    fun limitLeavesTheCursorOpenForTheNextRound() {
        val rig = Rig(serverRows = 200)
        rig.refresh()

        assertEquals(CardHistoryBackfill.Outcome.LIMIT, rig.run(maxPages = 2))

        assertEquals(listOf(3, 4), rig.fetched)
        assertEquals(80, rig.stored.size)
        assertFalse(rig.saved!!.done)
    }

    @Test
    fun cancellationDuringFetchCannotConsumeThePageEvenIfTheResponseIsEmpty() = runBlocking {
        for (rows in listOf(emptyList(), listOf("new"))) {
            var saved = CardHistoryCursor(nextPage = 4)
            val backfill = CardHistoryBackfill(
                pageSize = 20,
                loadCursor = { saved },
                saveCursor = { saved = it },
                fetchPage = {
                    currentCoroutineContext().cancel()
                    rows
                },
                store = { error("Cancelled data must not be saved") },
            )
            val job = launch { backfill.run() }
            job.join()
            assertTrue(job.isCancelled)
            assertEquals(CardHistoryCursor(nextPage = 4), saved)
        }
    }

    @Test
    fun cancellationIsNotSwallowed() {
        val backfill = CardHistoryBackfill<String>(
            pageSize = 20,
            loadCursor = { null },
            saveCursor = {},
            fetchPage = { throw CancellationException("取消") },
            store = { 0 },
        )

        assertThrows(CancellationException::class.java) { runBlocking { backfill.run() } }
    }
}
