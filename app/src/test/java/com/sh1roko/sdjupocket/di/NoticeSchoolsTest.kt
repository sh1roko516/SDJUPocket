package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.contracts.notice.*
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory.Campus
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory.School
import com.sh1roko.sdjupocket.data.mapping.decodeIndex
import com.sh1roko.sdjupocket.data.mapping.encodeIndex
import com.sh1roko.sdjupocket.data.session.AccountLifetime
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.school.SchoolSource
import com.sh1roko.sdjupocket.school.SchoolSources
import com.sh1roko.sdjupocket.ui.screen.NoticeRoute
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** Two incompatible source formats. The student, category, first headline and portal are identical. */
class NoticeSchoolsTest {
    private val accounts = AccountLifetime()
    private val modules = ModuleStore(ModuleSnapshot(), {})
    private var login = "same-student"
    private val disk = ConcurrentHashMap<String, String>()
    private val calls = AtomicInteger()
    private val opened = mutableListOf<String>()
    private val a = Portal("a")
    private val b = Portal("b")
    private val schools = SchoolSources(a.source(), b.source())
    private val bindings = NoticeBindings(accounts, modules, schools.project { it }, { login }) { Index(it) }
    private var beforeRequest: suspend (String) -> Unit = {}
    private var beforeCommit: suspend () -> Unit = {}
    private var modifyPage: (NoticeList) -> NoticeList = { it }

    private inner class Index(private val access: NoticeAccess) : NoticeIndexStore {
        override suspend fun read(category: NoticeCategory): NoticeList? {
            access.check()
            return disk[access.owner.key(category)]?.let {
                decodeIndex(access.owner.school, category, it, access.directory)
            }
        }

        override suspend fun write(category: NoticeCategory, list: NoticeList) {
            val json = encodeIndex(access.owner.school, list)
            beforeCommit()
            access.commit(currentCoroutineContext()) { disk[access.owner.key(category)] = json }
        }
    }

    private inner class Portal(val name: String) : NoticeDirectory, PublicNoticeSource {
        override val sections = if (name == "a") NoticeSections.Default else NoticeSections(
            NoticeCategory.Week to "本周安排", School to "学校动态",
        )
        val id = SchoolId("school-$name")
        val base = URI("https://portal.invalid/$name/list")
        val next = if (name == "a") "?page=2" else "next|42"
        fun source() = SchoolSource(id, NoticeAdapter(this) { _, _ -> NoticeProviders({ this }) })
        override fun categoryUrl(category: NoticeCategory) = "$base/${category.name}"
        override fun acceptsHeadline(address: String) = address.startsWith("https://portal.invalid/n/")
        override fun acceptsCursor(category: NoticeCategory, cursor: String) = cursor == next
        override fun canOpen(address: String) = acceptsHeadline(address) || address.startsWith("$base/")

        private suspend fun request() {
            calls.incrementAndGet()
            beforeRequest(name)
        }

        override suspend fun list(category: NoticeCategory, cursor: String?): NoticeList {
            check(category != Campus && (cursor == null || cursor == next))
            request()
            val title = if (cursor == null) "开放时间" else "时段 $name"
            val number = if (cursor == null) 42 else 43
            val item = if (name == "a") {
                val data = JSONObject("""{"label":"$title","link":"../n/$number"}""")
                Headline(data.getString("label"), "", base.resolve(data.getString("link")).toString())
            } else {
                val record = "$number|$title".split('|')
                Headline(record[1], "", base.resolve("/n/${record[0]}").toString())
            }
            return modifyPage(NoticeList(listOf(item), next.takeIf { cursor == null }, 1L))
        }

        override suspend fun article(item: Headline): Article {
            request()
            fun asset(mime: String) = NoticeResource {
                request()
                NoticeBytes(name.toByteArray(), mime)
            }
            return Article(item.title, name, "<p>$name</p>", asset("application/pdf"), mapOf("1" to asset("image/png")))
        }
    }

    private fun select(portal: Portal) = assertTrue(schools.select(schools.state.value, portal.id))
    private fun host() = NoticeHost(bindings.current())
    private fun window() = NoticeRoute(bindings.current(), true, { opened += it }, { fail() }).window

    @After fun retire() {
        accounts.rotate(accounts.generation) {}
    }

    @Test fun invalidProviderPagesNeverReplaceTheLastReadableSnapshot() = runBlocking {
        val current = host()
        val page = current.refresh(School).list
        val expected = disk.toMap()
        val item = page.items.single()
        for (invalid in listOf(
            page.copy(next = "invalid"),
            page.copy(items = listOf(item.copy(url = "https://other.invalid/"))),
            page.copy(items = listOf(item.copy(title = " "))),
        )) {
            modifyPage = { invalid }
            assertTrue(runCatching { current.refresh(School) }.exceptionOrNull() is NoticeError)
            assertSame(page, current.snapshot(School))
            assertEquals(expected, disk)
        }
        current.close()
    }

    @Test fun unsupportedSectionsDoNotReadDiskStartProvidersOrOpenInTheBrowser() = runBlocking {
        select(b)
        val current = host()
        assertEquals(listOf(NoticeCategory.Week, School), current.sections.categories)
        assertEquals(listOf("本周安排", "学校动态"), current.sections.labels)
        val page = window()
        page.openCategory(Campus)
        assertTrue(opened.isEmpty())
        assertTrue(runCatching { current.snapshot(Campus) }.exceptionOrNull() is NoticeError)
        assertTrue(runCatching { current.refresh(Campus) }.exceptionOrNull() is NoticeError)
        assertEquals(0, calls.get())
        page.openCategory(NoticeCategory.Week)
        assertEquals(listOf(b.categoryUrl(NoticeCategory.Week)), opened)
        assertEquals(b.next, current.refresh(NoticeCategory.Week).list.next)
    }

    @Test fun sameUrlNeverRebindsTheOriginalItemCursorOrBrowserCallback() = runBlocking {
        val route = window()
        val first = host()
        val left = first.refresh(School).list
        val old = left.items.single()
        assertSame(left, host().snapshot(School))
        route.openCategory(School)
        select(b)
        val second = host()
        assertNull(second.snapshot(School))
        val right = second.refresh(School).list
        val new = right.items.single()
        assertEquals(old, new)
        assertNotSame(old, new)
        val before = calls.get()
        assertTrue(runCatching { second.article(School, old) }.exceptionOrNull() is NoticeError)
        assertTrue(runCatching { second.refresh(School, left) }.exceptionOrNull() is NoticeListChanged)
        assertTrue(runCatching { second.refresh(Campus) }.exceptionOrNull() is NoticeError)
        assertEquals(before, calls.get())
        val article = second.article(School, new)
        assertEquals("b", article.meta)
        assertEquals("b", article.pdf!!.read().bytes.decodeToString())
        assertEquals("b", article.images.getValue("1").read().bytes.decodeToString())
        assertEquals("时段 b", second.refresh(School, right).list.items.last().title)
        route.open(new.url)
        window().openCategory(School)
        select(a)
        route.openCategory(School)
        assertEquals(listOf(a.categoryUrl(School), b.categoryUrl(School)), opened)
        val restored = host()
        val offline = calls.get()
        val again = restored.snapshot(School)!!
        assertEquals(left, again)
        assertEquals(offline, calls.get())
        assertTrue(runCatching { restored.article(School, old) }.exceptionOrNull() is NoticeError)
        assertEquals("a", restored.article(School, again.items.single()).meta)
        assertEquals("时段 a", restored.refresh(School, again).list.items.last().title)
        assertEquals(2, disk.size)
    }

    @Test fun latePaginationBodyAndAttachmentsDoNotSurviveARoundTrip() = runBlocking {
        val first = host()
        val page = first.refresh(School).list
        val row = page.items.single()
        val article = first.article(School, row)
        val entered = AtomicInteger()
        val ready = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        beforeRequest = {
            if (it == "a") {
                if (entered.incrementAndGet() == 4) ready.complete(Unit)
                withContext(NonCancellable) { release.await() }
            }
        }
        val work = listOf(
            async { first.refresh(School, page) }, async { first.article(School, row) },
            async { article.pdf!!.read() }, async { article.images.getValue("1").read() },
        )
        try {
            withTimeout(5_000) { ready.await() }
            select(b)
            assertEquals(b.next, host().refresh(School).list.next)
            select(a)
        } finally {
            release.complete(Unit)
        }
        withTimeout(5_000) { work.joinAll() }
        assertTrue(work.all { it.isCancelled })
        assertEquals(page, host().snapshot(School))
    }

    @Test fun schoolChangeBetweenEncodingAndCommitCannotOverwriteNewData() = runBlocking {
        val first = host()
        beforeCommit = { select(b); select(a) }
        assertTrue(runCatching { first.refresh(School) }.exceptionOrNull() is CancellationException)
        assertTrue(disk.isEmpty())
        beforeCommit = {}
        assertTrue(host().refresh(School).saved)
        val previous = host()
        accounts.rotate(0) { login = "another-student" }
        assertTrue(runCatching { previous.snapshot(School) }.exceptionOrNull() is CancellationException)
        val fresh = host()
        assertNull(fresh.snapshot(School))
        val current = fresh.refresh(School).list
        assertTrue(modules.setEnabled(Builtin.Notice, false, modules.current))
        assertTrue(modules.setEnabled(Builtin.Notice, true, modules.current))
        assertTrue(runCatching { fresh.snapshot(School) }.exceptionOrNull() is CancellationException)
        assertEquals(current, host().snapshot(School))
        assertEquals(2, disk.size)
    }
}
