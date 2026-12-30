package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.dev.ComputeResult.Failure
import com.sh1roko.sdjupocket.dev.ComputeResult.Page
import com.sh1roko.sdjupocket.dev.ComputeResult.Text
import com.sh1roko.sdjupocket.extensions.PluginJson
import com.sh1roko.sdjupocket.platform.runtime.PageEvent
import com.sh1roko.sdjupocket.platform.runtime.PageNode
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PageRuntimeTest {
    @get:Rule val dir = TemporaryFolder()
    private val shelf by lazy { ExtensionShelf(dir.root) }
    private val owner by lazy { install("demo.checklist") }
    private val ack = Text("rendered")
    private val render = """{"op":"render","state":"first","sections":[{"id":"main","title":"","nodes":[
        {"id":"task","type":"toggle","label":"今日任务","checked":0},
        {"id":"clear","type":"button","label":"重置","enabled":0}]}]}""".encodeToByteArray()
    private val patch = """{"op":"patch","state":"second","changes":[
        {"id":"task","type":"toggle","label":"今日任务","checked":1}]}""".encodeToByteArray()
    private val write = """{"op":"set","key":"count","value":"1"}""".encodeToByteArray()

    private fun install(id: String): Entry {
        val file = File(System.getProperty("shell.examples"), "examples/$id.sdplugin")
        return shelf.install(file.inputStream().use(Preview::read)).byId.getValue(id)
    }

    private fun count() = ServiceStore(dir.root).begin().get(owner.digest, "count")

    private fun timetable(week: Int) = """{"op":"render","title":"课表","state":"$week","sections":[
        {"id":"main","title":"","nodes":[
        {"id":"week","type":"pager","label":"第$week 周","index":$week,"count":3},
        {"id":"grid","type":"grid","presentation":"timetable","label":"课表",
         "columns":["周一"],"rows":["1"],"cells":[]}]}]}""".encodeToByteArray()

    @Test fun preparingANeighbourDoesNotPublishWritesOrReplayTheTurn() = runBlocking {
        var calls = 0
        val runtime = ServiceRuntime(shelf) { _, _, exchange ->
            if (++calls == 1) exchange(timetable(1)) else {
                exchange(write)
                exchange(timetable(2))
            }
            ack
        }
        val first = runtime.run(owner) as Page
        assertNull(runtime.prepareTurn(owner, PageInteraction(first, PageEvent("week", "previous"))))
        assertNull(runtime.prepareTurn(owner, PageInteraction(first, PageEvent("week", "open"))))
        val event = PageEvent("week", "next")
        val staged = requireNotNull(runtime.prepareTurn(owner, PageInteraction(first, event)))
        assertEquals(2, staged.target.pager.index)
        assertNull(count())
        assertFalse(staged.matches(owner, PageInteraction(first, PageEvent("week", "open"))))
        assertSame(staged.page, runtime.run(owner, PageInteraction(first, event), prepared = staged))
        assertEquals(2, calls)
        assertEquals("1", count())
    }

    @Test fun obsoleteNeighboursCannotOverwriteNewerServiceDataOrSurviveRevocation() = runBlocking {
        var calls = 0
        val runtime = ServiceRuntime(shelf) { _, _, exchange ->
            if (++calls == 2) exchange(write)
            exchange(timetable(if (calls == 1) 1 else 2))
            ack
        }
        val turn = PageInteraction(runtime.run(owner) as Page, PageEvent("week", "next"))
        val prepared = requireNotNull(runtime.prepareTurn(owner, turn))
        ServiceStore(dir.root).begin().apply { set(owner.digest, "count", "2") }.commit()
        assertNotSame(prepared.page, runtime.run(owner, turn, prepared = prepared))
        assertEquals(3, calls)
        assertEquals("2", count())
        val pending = requireNotNull(runtime.prepareTurn(owner, turn))
        shelf.clearData(owner)
        assertFalse(pending.current())
        assertEquals(Failure.STALE, runtime.run(owner, turn, prepared = pending))
        assertNull(count())
    }

    @Test fun speculativeWorkRequiresTheExactNeighbourAndDisallowsEvents() = runBlocking {
        val first = ServiceRuntime(shelf) { _, _, exchange ->
            exchange(timetable(1))
            ack
        }.run(owner) as Page
        val turn = PageInteraction(first, PageEvent("week", "next"))
        for (invalid in listOf(false, true)) {
            val runtime = ServiceRuntime(shelf) { _, _, exchange ->
                exchange(write)
                if (invalid) exchange("""{"op":"poll","capability":"demo.books.read@1","topic":"read"}""".encodeToByteArray())
                exchange(timetable(if (invalid) 2 else 3))
                ack
            }
            assertNull(runtime.prepareTurn(owner, turn))
            assertNull(count())
        }
    }

    @Test fun foregroundTurnCancelsOtherWorkerAndReleasesBothPreviews() = runBlocking {
        var calls = 0
        val slow = CompletableDeferred<Unit>()
        val runtime = ServiceRuntime(shelf) { _, _, exchange ->
            when (++calls) {
                1 -> exchange(timetable(2))
                2 -> { exchange(write); exchange(timetable(3)) }
                else -> { slow.complete(Unit); awaitCancellation() }
            }
            ack
        }
        val current = runtime.run(owner) as Page
        val window = PagerWindow()
        val read = launch { window.populate(runtime, owner, current) }
        withTimeout(5_000L) { slow.await() }
        assertEquals(3, window[3]?.pager?.index)
        val turn = PageInteraction(current, PageEvent("week", "next"))
        val pending = requireNotNull(window.take(owner, turn))
        withTimeout(2_000L) { read.join() }
        assertNull(window[1])
        assertNull(window[3])
        assertNull(count())
        assertSame(pending.page, runtime.run(owner, turn, prepared = pending))
        assertEquals("1", count())
    }

    @Test fun pageHasPrivateStateAndPatchesOnlyTheTarget() = runBlocking {
        var calls = 0
        val runtime = ServiceRuntime(shelf) { input, depth, exchange ->
            assertEquals(0, depth)
            val envelope = PluginJson(input.preferences.decodeToString()).parse()
            assertEquals("page", envelope.string("kind"))
            val event = PluginJson(envelope.string("payload")).parse()
            val fields = listOf("state", "target", "value").map(event::string)
            if (++calls == 1) {
                assertEquals(listOf("", "", ""), fields)
                exchange(render)
            } else {
                assertEquals(listOf("first", "task", "1"), fields)
                exchange(write)
                exchange(patch)
            }
            ack
        }
        val first = runtime.run(owner) as Page
        for (event in listOf(PageEvent("task", "0"), PageEvent("missing", ""), PageEvent("clear", ""))) {
            assertEquals(Failure.STALE, runtime.run(owner, PageInteraction(first, event)))
        }
        val second = runtime.run(owner, PageInteraction(first, PageEvent("task", "1"))) as Page
        assertEquals(2, calls)
        assertEquals("second", second.content.state)
        val old = first.content.sections.single().nodes
        val updated = second.content.sections.single().nodes
        assertFalse((old[0] as PageNode.Toggle).checked)
        assertTrue((updated[0] as PageNode.Toggle).checked)
        assertSame(old[1], updated[1])
        assertEquals("1", count())
    }

    @Test fun invalidOrUnacknowledgedFramesNeverCommitWrites() = runBlocking {
        suspend fun attempt(vararg operations: ByteArray, result: ComputeResult = ack) {
            val runtime = ServiceRuntime(shelf) { _, _, exchange ->
                exchange(write)
                for (operation in operations) exchange(operation)
                result
            }
            assertTrue(runtime.run(owner) is Failure)
            assertNull(count())
        }
        attempt()
        attempt(patch)
        attempt(render, render)
        attempt(render, write)
        attempt(render, result = Text("ok"))
        attempt(render, result = Failure.SCRIPT)
    }

    @Test fun eventsBecomeStaleWhenDataIsClearedOrTheArchiveChanges() = runBlocking {
        val runtime = ServiceRuntime(shelf) { _, _, exchange ->
            exchange(render)
            ack
        }
        val first = runtime.run(owner) as Page
        val event = PageEvent("task", "1")
        val never = ServiceRuntime(shelf) { _, _, _ -> error("stale event reached interpreter") }
        val foreign = Page(first.content, "different", first.generation, first.schoolSession)
        assertEquals(Failure.STALE, never.run(owner, PageInteraction(foreign, event)))
        ExtensionShelf(dir.root).clearData(owner)
        assertNotEquals(first.generation, ExtensionShelf.revisions.value)
        assertEquals(Failure.STALE, never.run(owner, PageInteraction(first, event)))
    }

    @Test fun repeatReadsReuseMetadataButCheckTheEntirePackage() {
        val cached = owner
        assertSame(cached.spec, shelf.load().byId.getValue(owner.spec.id).spec)
        val archive = File(dir.root, owner.fileName)
        val timestamp = archive.lastModified()
        val bytes = archive.readBytes()
        bytes[0] = 0
        archive.writeBytes(bytes)
        archive.setLastModified(timestamp)
        assertEquals(listOf(owner.fileName), shelf.load().damaged)
    }

    @Test fun servicesCannotDrawOverTheirCaller() = runBlocking {
        val planner = install("demo.planner")
        val library = install("demo.library")
        val capability = "demo.books.read@1"
        shelf.select(planner, capability, library)
        val call = """{"op":"call","capability":"$capability","payload":"{}"}""".encodeToByteArray()
        val runtime = ServiceRuntime(shelf) { input, _, exchange ->
            val kind = PluginJson(input.preferences.decodeToString()).parse().string("kind")
            exchange(if (kind == "call") render else call)
            ack
        }
        assertEquals(Failure.SERVICE, runtime.run(planner))
        val ordinary = ServiceRuntime(shelf) { _, _, exchange ->
            exchange(render)
            ack
        }
        assertEquals(Failure.SERVICE, ordinary.run(library))
    }
}
