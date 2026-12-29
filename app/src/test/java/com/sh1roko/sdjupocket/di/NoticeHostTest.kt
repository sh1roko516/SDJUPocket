package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.contracts.notice.*
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory.School
import com.sh1roko.sdjupocket.data.session.AccountLifetime
import com.sh1roko.sdjupocket.features.notice.NoticeCapabilities
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.modules.ModuleStore
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class NoticeHostTest {
    private val row = Headline("Sample", "", "https://example.org/sample")
    private val accounts = AccountLifetime()
    private val modules = ModuleStore(ModuleSnapshot(), {})
    private var starts = 0
    private var reads = 0
    private var requests = 0
    private var writes = 0
    private var cached: NoticeList? = null
    private var onRequest: suspend () -> Unit = {}
    private var onDownload: suspend () -> Unit = {}
    private val services = AccountServices(accounts, modules, Builtin.Notice, NoticeCapabilities.reader) {
        starts++
        val public = object : PublicNoticeSource {
            override suspend fun list(category: NoticeCategory, cursor: String?): NoticeList {
                requests++
                onRequest()
                return NoticeList(listOf(row.copy(title = "update $requests")), "next", requests.toLong())
            }

            override suspend fun article(item: Headline): Article {
                val file = NoticeResource {
                    reads++
                    onDownload()
                    NoticeBytes(byteArrayOf(), "image/png")
                }
                return Article("Test", "", "", file, mapOf("https://reader.invalid/img/0" to file))
            }
        }
        val index = object : NoticeIndexStore {
            override suspend fun read(category: NoticeCategory): NoticeList? = cached
            override suspend fun write(category: NoticeCategory, list: NoticeList) {
                writes++
                cached = list
            }
        }
        noticeRuntime({ public }, { index })
    }

    private fun host() = NoticeHost(services.current())

    @After fun retire() {
        accounts.rotate(accounts.generation) {}
    }

    @Test fun closeRevokesOnlyThisWindowsFilesWithoutRestartingTheOtherWindow() = runBlocking {
        val first = host()
        val second = host()
        assertEquals(0, starts)
        val item = first.refresh(School).list.items.single()
        val article = first.article(School, item)
        first.close()
        first.close()
        assertTrue(runCatching { article.pdf!!.read() }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching { article.images.values.single().read() }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching { first.snapshot(School) }.exceptionOrNull() is CancellationException)
        assertEquals(0, reads)
        second.article(School, item).pdf!!.read()
        assertEquals(1, reads)
        assertEquals(1, starts)
        second.close()
    }

    @Test fun staleWindowCannotReplaceTheNewFirstPageWhileAppending() = runBlocking {
        val first = host()
        val second = host()
        val old = first.refresh(School).list
        val fresh = second.refresh(School).list
        assertTrue(runCatching { first.refresh(School, old) }.exceptionOrNull() is NoticeListChanged)
        assertEquals(2, requests)
        assertEquals(2, writes)
        assertSame(fresh, first.snapshot(School))
        assertEquals(fresh, cached)
        assertEquals(1, starts)
    }

    @Test fun snapshotIsAvailableWhileAnotherWindowIsFetching() = runBlocking {
        val first = host()
        val old = first.refresh(School).list
        val started = CompletableDeferred<Unit>()
        onRequest = { started.complete(Unit); awaitCancellation() }
        val second = host()
        val pending = async { second.refresh(School) }
        withTimeout(5_000) {
            started.await()
            assertSame(old, first.snapshot(School))
            second.close()
            pending.join()
        }
        assertTrue(pending.isCancelled)
        assertEquals(1, writes)
    }

    @Test fun everyResourceIsRevokedOnLogoutAndReactivation() = runBlocking {
        val first = host()
        val image = first.article(School, first.refresh(School).list.items.single()).images.values.single()
        image.read()
        accounts.rotate(0) {}
        assertTrue(runCatching { image.read() }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching { first.refresh(School) }.exceptionOrNull() is CancellationException)
        val next = host()
        val pdf = next.article(School, next.snapshot(School)!!.items.single()).pdf!!
        val started = CompletableDeferred<Unit>()
        onDownload = { started.complete(Unit); awaitCancellation() }
        cached = null // A reactivated host must not return the previous service's in-memory page.
        val download = async { pdf.read() }
        withTimeout(5_000) {
            started.await()
            assertTrue(modules.setEnabled(Builtin.Notice, false, modules.current))
            assertTrue(modules.setEnabled(Builtin.Notice, true, modules.current))
            download.join()
        }
        assertTrue(download.isCancelled)
        assertTrue(runCatching { pdf.read() }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching { next.snapshot(School) }.exceptionOrNull() is CancellationException)
        assertEquals(2, reads)
        assertNull(host().snapshot(School))
        assertEquals(3, starts)
    }
}
