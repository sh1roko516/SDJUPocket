package com.sh1roko.sdjupocket.features.notice

import com.sh1roko.sdjupocket.contracts.notice.Article
import com.sh1roko.sdjupocket.contracts.notice.CampusNoticeSource
import com.sh1roko.sdjupocket.contracts.notice.Headline
import com.sh1roko.sdjupocket.contracts.notice.NoticeBytes
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory.Campus
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory.School
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory.Week
import com.sh1roko.sdjupocket.contracts.notice.NoticeError
import com.sh1roko.sdjupocket.contracts.notice.NoticeIndexStore
import com.sh1roko.sdjupocket.contracts.notice.NoticeList
import com.sh1roko.sdjupocket.contracts.notice.NoticeResource
import com.sh1roko.sdjupocket.contracts.notice.PublicNoticeSource
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeServiceTest {
    private fun headline(i: Int) = Headline("Item $i", "", "https://example.org/$i")
    private val first = NoticeList(listOf(headline(1)), "second", 100)
    private val cache = mutableMapOf<NoticeCategory, NoticeList>()
    private var reads = 0
    private var readFailure: Exception? = null
    private var writeFailure: Exception? = null
    private var beforeWrite: suspend () -> Unit = {}
    private val store = object : NoticeIndexStore {
        override suspend fun read(category: NoticeCategory): NoticeList? {
            reads++
            readFailure?.let { throw it }
            return cache[category]
        }

        override suspend fun write(category: NoticeCategory, list: NoticeList) {
            beforeWrite()
            writeFailure?.let { throw it }
            cache[category] = list
        }
    }

    private inner class FakeSource(private val name: String) : PublicNoticeSource, CampusNoticeSource {
        val requests = mutableListOf<Pair<NoticeCategory, String?>>()
        var load: suspend () -> NoticeList = { first }
        var fileReads = 0
        var articleReads = 0
        override suspend fun list(category: NoticeCategory, cursor: String?): NoticeList {
            requests += category to cursor
            return load()
        }

        override suspend fun article(item: Headline): Article {
            articleReads++
            val file = NoticeResource {
                fileReads++
                NoticeBytes(byteArrayOf(1), "image/png")
            }
            return Article(name, "", "", file, mapOf("https://reader.invalid/img/0" to file))
        }
    }

    private val public = FakeSource("public")
    private val campus = FakeSource("campus")
    private val service = NoticeService(public, campus, store)

    @Test fun liveSnapshotsAreIndependentOfProviderMutationAndOtherReaders() = runBlocking {
        val mutableRows = mutableListOf(headline(1))
        public.load = { first.copy(items = mutableRows) }
        val live = service.refresh(School).list
        mutableRows.clear()
        cache.clear()
        assertEquals(first, live)
        assertTrue(live === service.snapshot(School))
        assertNull(NoticeService(public, campus, store).snapshot(School))
    }

    @Test fun revisitingCategoryKeepsLiveCursorEvenWhenPersistenceFailed() = runBlocking {
        cache[School] = first
        val cached = service.snapshot(School)!!
        repeat(100) { assertTrue(cached === service.snapshot(School)) }
        assertEquals(1, reads)
        writeFailure = IOException()
        public.load = { NoticeList(listOf(headline(2)), "third", 200) }
        val live = service.refresh(School, cached).list
        assertNull(service.snapshot(Week))
        assertTrue(live === service.snapshot(School))
        assertEquals(2, reads)
        public.load = { NoticeList(listOf(headline(3)), null, 300) }
        assertEquals(3, service.refresh(School, live).list.items.size)
        assertEquals(School to "third", public.requests.last())
        assertEquals(first, cache[School])
    }

    @Test fun snapshotsAreLocalAndNetworkFailuresNeverReplaceThem() = runBlocking {
        cache[Week] = first
        assertEquals(first, service.snapshot(Week))
        assertNull(service.snapshot(School))
        assertTrue(public.requests.isEmpty())
        public.load = { throw IOException() }
        assertTrue(runCatching { service.refresh(Week) }.exceptionOrNull() is IOException)
        assertEquals(first, cache[Week])
        public.load = { NoticeList(emptyList(), null, 200) }
        assertTrue(service.refresh(Week).saved)
        assertEquals(emptyList<Headline>(), service.snapshot(Week)?.items)
    }

    @Test fun brokenCacheDoesNotBlockRefreshOrHideLiveResults() = runBlocking {
        readFailure = IOException()
        writeFailure = IOException()
        assertNull(service.snapshot(School))
        val result = service.refresh(School)
        assertEquals(first, result.list)
        assertFalse(result.saved)
        assertTrue(cache.isEmpty())
    }

    @Test fun cancellationIsNeverReportedAsAnOrdinaryCacheFailure() = runBlocking {
        readFailure = CancellationException()
        writeFailure = CancellationException()
        assertTrue(runCatching { service.snapshot(School) }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching { service.refresh(School) }.exceptionOrNull() is CancellationException)
    }

    @Test fun cancelledReturnFromStorageInvalidatesThePreCommitCursor() = runBlocking {
        val old = service.refresh(School).list
        val committed = NoticeList(listOf(headline(2)), "next", 200)
        public.load = { committed }
        writeFailure = CancellationException()
        assertTrue(runCatching { service.refresh(School) }.exceptionOrNull() is CancellationException)
        // Reproduce a local write that finished before cancellation reached the awaiting caller.
        cache[School] = committed
        writeFailure = null
        assertTrue(runCatching { service.refresh(School, old) }.exceptionOrNull() is NoticeError)
        assertEquals(committed, service.snapshot(School))
    }

    @Test fun missingCampusSourceDoesNotRedirectToThePublicProvider() = runBlocking {
        cache[Campus] = first
        val offline = NoticeService(public, null, store)
        assertEquals(first, offline.snapshot(Campus))
        assertTrue(runCatching { offline.refresh(Campus) }.exceptionOrNull() is NoticeError)
        assertTrue(runCatching { offline.article(Campus, offline.snapshot(Campus)!!.items.single()) }.exceptionOrNull() is NoticeError)
        assertEquals(first, offline.refresh(School).list)
        assertEquals("public", offline.article(School, offline.snapshot(School)!!.items.single()).heading)
        assertEquals(listOf(School to null), public.requests)
    }

    @Test fun paginationUsesTheSameSourceAndStopsAfterTheFinalCursor() = runBlocking {
        val previous = service.refresh(Campus).list
        campus.load = { NoticeList(listOf(headline(1), headline(2)), null, 200) }
        val next = service.refresh(Campus, previous).list
        assertEquals(NoticeList(listOf(headline(1), headline(2)), null, 100), next)
        assertEquals(next, service.refresh(Campus, next).list)
        assertEquals(next, cache[Campus])
        assertEquals("campus", service.article(Campus, next.items.last()).heading)
        assertEquals(listOf(Campus to null, Campus to "second"), campus.requests)
        assertTrue(public.requests.isEmpty())
    }

    @Test fun pagingPastTheEndKeepsTheActualSaveStatusWithoutAnotherReadOrWrite() = runBlocking {
        public.load = { first.copy(next = null) }
        writeFailure = IOException()
        val unsaved = service.refresh(School)
        assertFalse(unsaved.saved)
        writeFailure = null
        assertFalse(service.refresh(School, unsaved.list).saved)
        assertTrue(cache.isEmpty())

        public.load = { NoticeList((1..501).map(::headline), null, 200) }
        val overflow = service.refresh(School)
        val savedPart = checkNotNull(service.snapshot(School))
        assertFalse(service.refresh(School, overflow.list).saved)
        assertTrue(service.refresh(School, savedPart).saved)
        assertEquals(2, public.requests.size)
        assertEquals(1, reads)
    }

    @Test fun overflowPreservesTheLastWholePageAndItsCursor() = runBlocking {
        val whole = NoticeList((1..499).map(::headline), "second", 100)
        cache[Week] = whole
        public.load = { NoticeList(listOf(headline(500), headline(501)), "third", 200) }
        val result = service.refresh(Week, service.snapshot(Week)!!)
        assertFalse(result.saved)
        assertEquals(501, result.list.items.size)
        assertEquals("third", result.list.next)
        assertEquals(whole, cache[Week])
        val reopened = service.snapshot(Week)!!
        assertEquals(whole, reopened)
        assertEquals(result.list, service.refresh(Week, reopened).list)
    }

    @Test fun anotherWindowReadingOrFailingOfflineDoesNotRevokeLiveTails() = runBlocking {
        val whole = NoticeList((1..499).map(::headline), "second", 100)
        cache[Week] = whole
        public.load = { NoticeList(listOf(headline(500), headline(501)), "third", 200) }
        val a = service.refresh(Week, service.snapshot(Week)!!).list
        val disk = service.snapshot(Week)!!
        val b = service.refresh(Week, disk).list
        assertEquals(a, b)
        public.load = { throw IOException() }
        assertTrue(runCatching { service.refresh(Week) }.exceptionOrNull() is IOException)
        public.load = { NoticeList(listOf(headline(502)), "fourth", 210) }
        val nextA = service.refresh(Week, a).list
        val nextB = service.refresh(Week, b).list
        assertEquals(502, nextA.items.size)
        assertEquals(nextA, nextB)
        assertEquals(whole, cache[Week])
        assertTrue(runCatching { service.refresh(Week, a) }.exceptionOrNull() is NoticeError)
        public.load = { first }
        service.refresh(Week)
        for (page in listOf(disk, nextA, nextB)) {
            assertTrue(runCatching { service.refresh(Week, page) }.exceptionOrNull() is NoticeError)
        }
    }

    private suspend fun twoWindowPages(): Pair<NoticeList, NoticeList> {
        cache[Week] = NoticeList((1..499).map(::headline), "second", 100)
        public.load = { NoticeList(listOf(headline(500), headline(501)), "third", 200) }
        val tail = service.refresh(Week, service.snapshot(Week)!!).list
        val whole = service.snapshot(Week)!!
        public.load = { NoticeList(listOf(headline(499), headline(500)), "third", 250) }
        return tail to whole
    }

    @Test fun failedAppendFromAnotherWindowKeepsTheOriginalTailUntilAReplacementCommits() = runBlocking {
        val (tail, whole) = twoWindowPages()
        writeFailure = IOException()
        val live = service.refresh(Week, whole)
        assertFalse(live.saved)
        assertEquals(500, live.list.items.size)
        assertTrue(live.list === service.snapshot(Week))
        writeFailure = null
        public.load = { NoticeList(listOf(headline(502)), "fourth", 300) }
        val next = service.refresh(Week, tail)
        assertEquals(502, next.list.items.size)
        assertTrue(live.list === service.snapshot(Week))
        public.load = { NoticeList(emptyList(), null, 310) }
        assertTrue(service.refresh(Week, live.list).saved)
        assertTrue(runCatching { service.refresh(Week, next.list) }.exceptionOrNull() is NoticeError)
    }

    @Test fun cancelledWriteBeforeCommitRevalidatesDiskAndPreservesBothCursors() = runBlocking {
        val (tail, whole) = twoWindowPages()
        beforeWrite = { awaitCancellation() }
        val pending = async(start = CoroutineStart.UNDISPATCHED) { service.refresh(Week, whole) }
        pending.cancelAndJoin()
        assertTrue(pending.isCancelled)
        beforeWrite = {}
        public.load = { NoticeList(listOf(headline(502)), "fourth", 300) }
        val next = service.refresh(Week, tail)
        assertEquals(502, next.list.items.size)
        assertTrue(whole === service.snapshot(Week))
        assertEquals(2, reads)
        public.load = { NoticeList(listOf(headline(500)), null, 310) }
        assertTrue(service.refresh(Week, whole).saved)
        assertTrue(runCatching { service.refresh(Week, next.list) }.exceptionOrNull() is NoticeError)
    }

    @Test fun cancelledWriteAfterCommitReplacesBothCursorsBeforeAnyNewRequest() = runBlocking {
        val (tail, whole) = twoWindowPages()
        writeFailure = CancellationException()
        assertTrue(runCatching { service.refresh(Week, whole) }.exceptionOrNull() is CancellationException)
        writeFailure = null
        val replacement = NoticeList((1..500).map(::headline), "third", 100)
        cache[Week] = replacement
        for (page in listOf(tail, whole)) {
            assertTrue(runCatching { service.refresh(Week, page) }.exceptionOrNull() is NoticeError)
        }
        assertEquals(replacement, service.snapshot(Week))
        assertEquals(2, public.requests.size)
        assertEquals(2, reads)
    }

    @Test fun duplicateHeadlinesCannotProduceDuplicateListKeys() = runBlocking {
        val duplicate = first.copy(items = listOf(headline(1), headline(1).copy(title = "Same URL")))
        cache[School] = duplicate
        assertEquals(first, service.snapshot(School))
        public.load = { duplicate }
        assertEquals(first, service.refresh(School).list)
        assertEquals(first, cache[School])
    }

    @Test fun oversizedFirstPageCannotPersistACursorPastOmittedItems() = runBlocking {
        public.load = { NoticeList((1..501).map(::headline), "second", 100) }
        assertEquals(501, service.refresh(School).list.items.size)
        assertEquals(500, cache.getValue(School).items.size)
        assertNull(cache.getValue(School).next)
        assertEquals(cache.getValue(School), service.snapshot(School))
    }

    @Test fun providerReturningAfterCancellationCannotPublish() = runBlocking {
        public.load = {
            try {
                awaitCancellation()
            } catch (_: CancellationException) {
                first
            }
        }
        val pending = async(start = CoroutineStart.UNDISPATCHED) { service.refresh(Week) }
        pending.cancelAndJoin()
        assertTrue(pending.isCancelled)
        assertTrue(cache.isEmpty())
        assertEquals(first, service.refresh(Campus).list)
    }

    @Test fun closingAccountCancelsPendingCallsAndRevokesExistingResources() = runBlocking {
        val article = service.article(Campus, service.refresh(Campus).list.items.single())
        val image = article.images.values.single()
        image.read()
        campus.load = {
            try {
                awaitCancellation()
            } catch (_: CancellationException) {
                throw IOException("Connection closed")
            }
        }
        val pending = async(start = CoroutineStart.UNDISPATCHED) { service.refresh(Campus) }
        service.close()
        service.close()
        withTimeout(2_000) { pending.join() }
        assertTrue(pending.isCancelled)
        assertTrue(runCatching { image.read() }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching { article.pdf!!.read() }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching { service.snapshot(Week) }.exceptionOrNull() is CancellationException)
        assertEquals(1, campus.fileReads)
    }

    @Test fun articleOwnershipSurvivesRefreshButCannotCrossFeedsOrLogins() = runBlocking {
        val original = service.refresh(School).list.items.single()
        val other = NoticeService(public, campus, store)
        val restored = other.snapshot(School)!!.items.single()
        val foreign = other.refresh(School).list.items.single()
        val wrongCategory = service.refresh(Week).list.items.single()
        service.refresh(School)
        for (row in listOf(restored, foreign, wrongCategory, original.copy(), first.items.single())) {
            assertEquals(original, row)
            assertTrue(runCatching { service.article(School, row) }.exceptionOrNull() is NoticeError)
        }
        assertEquals(0, public.articleReads)
        assertEquals("public", service.article(School, original).heading)
        assertEquals("public", other.article(School, restored).heading)
        assertEquals(2, public.articleReads)
        other.close()
    }

    @Test fun onlyTheLatestPageFromThisAccountAndCategoryCanBeAppended() = runBlocking {
        val old = service.refresh(Week).list
        val sameDataDifferentSession = NoticeService(public, campus, store).refresh(Week).list
        val wrongCategory = service.refresh(School).list
        val fresh = service.refresh(Week).list
        val requests = public.requests.size
        for (foreign in listOf(old, sameDataDifferentSession, wrongCategory, fresh.copy())) {
            assertTrue(runCatching { service.refresh(Week, foreign) }.exceptionOrNull() is NoticeError)
        }
        assertEquals(requests, public.requests.size)
        assertEquals(first, cache[Week])
    }
}
