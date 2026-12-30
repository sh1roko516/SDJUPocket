package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.dev.ComputeResult.Failure
import com.sh1roko.sdjupocket.dev.ComputeResult.Page
import com.sh1roko.sdjupocket.dev.ComputeResult.Text
import com.sh1roko.sdjupocket.extensions.PluginJson
import com.sh1roko.sdjupocket.platform.runtime.PageEvent
import com.sh1roko.sdjupocket.platform.runtime.PageNode
import java.io.File
import kotlinx.coroutines.runBlocking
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
