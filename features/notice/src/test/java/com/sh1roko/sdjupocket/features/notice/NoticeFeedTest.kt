package com.sh1roko.sdjupocket.features.notice

import com.sh1roko.sdjupocket.contracts.notice.*
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class NoticeFeedTest {
    private fun list(title: String) = NoticeList(listOf(Headline(title, "", "https://example.org/$title")), "page2", 1)
    private inner class Reader(
        val fetch: suspend (NoticeCategory, NoticeList?) -> NoticeList,
    ) : NoticeReaderService {
        override suspend fun snapshot(category: NoticeCategory) = list(category.name)
        override suspend fun refresh(category: NoticeCategory, previous: NoticeList?) =
            NoticeRefresh(fetch(category, previous))
        override suspend fun article(category: NoticeCategory, item: Headline): Article = error("unused")
    }

    @Test fun eachCategoryShowsOwnCacheBeforeRefreshAndLateFailuresAreIgnored() = runBlocking {
        val gates = NoticeCategory.entries.associateWith { CompletableDeferred<Unit>() }
        val reader = Reader { category, _ ->
            withContext(NonCancellable) { gates.getValue(category).await() }
            if (category == Week) error("old network failure")
            list("updated-" + category.name)
        }
        val feed = NoticeFeed(reader, this)
        for (category in NoticeCategory.entries) {
            feed.load(category)
            yield()
            assertEquals(list(category.name), feed.ui.value.list)
            assertTrue(feed.ui.value.loading)
        }
        gates.getValue(Campus).complete(Unit)
        yield()
        gates.getValue(School).complete(Unit)
        gates.getValue(Week).complete(Unit)
        yield()
        assertEquals(NoticeState(Campus, list("updated-Campus")), feed.ui.value)
    }

    @Test fun offlineFailureKeepsSnapshotAndAnEmptySuccessReplacesIt() = runBlocking {
        var calls = 0
        val empty = NoticeList(emptyList(), null)
        val feed = NoticeFeed(Reader { _, _ ->
            if (calls++ == 0) error("sensitive failure details")
            empty
        }, this)
        feed.load(Week)
        feed.load(Week)
        yield()
        assertEquals(1, calls)
        assertEquals(list("Week"), feed.ui.value.list)
        assertFalse(feed.ui.value.warning.orEmpty().contains("sensitive"))
        assertFalse(feed.ui.value.loading)
        feed.load(Week)
        yield()
        assertEquals(NoticeState(Week, empty), feed.ui.value)
    }

    @Test fun staleFirstRequestCannotOverwriteNewVisitToSameCategory() = runBlocking {
        var calls = 0
        val first = CompletableDeferred<Unit>()
        val feed = NoticeFeed(Reader { _, _ ->
            val request = ++calls
            if (request == 1) withContext(NonCancellable) { first.await() }
            list(request.toString())
        }, this)
        feed.load(School)
        yield()
        feed.load(Week)
        yield()
        feed.load(School)
        yield()
        first.complete(Unit)
        yield()
        assertEquals(NoticeState(School, list("3")), feed.ui.value)
    }
}
