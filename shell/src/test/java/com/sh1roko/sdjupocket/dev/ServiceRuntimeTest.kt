package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.extensions.PluginJson
import com.sh1roko.sdjupocket.dev.ComputeResult.Failure
import com.sh1roko.sdjupocket.dev.ComputeResult.Text
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private typealias Exchange = suspend (ByteArray) -> ByteArray
private suspend fun Exchange.send(request: String) = invoke(request.encodeToByteArray()).decodeToString()

/** The fake substitutes for JS only. All calls, grants, events and commits pass through the real host. */
class ServiceRuntimeTest {
    @get:Rule val dir = TemporaryFolder()
    private val shelf by lazy { ExtensionShelf(dir.root) }
    private lateinit var planner: Entry
    private lateinit var library: Entry
    private val capability = "demo.books.read@1"
    private val call = """{"op":"call","capability":"demo.books.read@1","payload":"{\"pages\":25}"}"""
    private val emit = """{"op":"emit","topic":"reading","value":"25"}"""
    private val poll = """{"op":"poll","capability":"demo.books.read@1","topic":"reading"}"""
    private val update = """{"op":"set","key":"count","value":"1"}"""
    private val get = """{"op":"get","key":"count"}"""
    private val ok = """{"ok":true,"value":null}"""
    private val done = Text("done")
    private val neverRun = ServiceInterpreter { _, _, _ -> throw AssertionError("Unexpected execution") }

    private fun install(id: String): Entry {
        val file = File(System.getProperty("shell.examples"), "examples/$id.sdplugin")
        val preview = file.inputStream().use(Preview::read)
        return shelf.install(preview).byId.getValue(id)
    }

    @Before fun installPlugins() {
        planner = install("demo.planner")
        library = install("demo.library")
    }

    private fun grant() { shelf.select(planner, capability, library) }
    private fun data() = ServiceStore(dir.root).begin()

    private fun assertEmpty() {
        val tx = data()
        assertNull(tx.get(planner.digest, "count"))
        assertNull(tx.get(library.digest, "count"))
        assertNull(tx.poll(library.digest, planner.digest, capability, "reading"))
    }

    @Test fun explicitGrantSurvivesRestartAndRoutesOnlyTheSelectedCapabilityAndOwnSettings() = runBlocking {
        assertTrue(shelf.load().resolution.getValue(planner.spec.id).ready)
        assertEquals(capability, shelf.load().missingSource(planner))
        assertEquals(Failure.SOURCE, ServiceRuntime(shelf, neverRun).run(planner))
        grant()
        assertNull(shelf.load().missingSource(planner))
        shelf.setValue(planner, "pages", "25")
        shelf.setValue(library, "title", "操作系统")
        val depths = mutableListOf<Int>()
        val runtime = ServiceRuntime(ExtensionShelf(dir.root)) { input, depth, exchange ->
            depths += depth
            val request = PluginJson(input.preferences.decodeToString()).parse()
            val settings = request.obj("settings")
            if (depth == 0) {
                assertEquals("run", request.string("kind"))
                assertEquals("", request.string("capability"))
                assertEquals(setOf("pages"), settings.keys)
                assertEquals("25", settings.string("pages"))
                assertEquals(ok, exchange.send(get))
                assertEquals(ok, exchange.send(update))
                assertEquals("""{"ok":true,"value":"推荐《操作系统》"}""", exchange.send(call))
                assertEquals("""{"ok":true,"value":"25"}""", exchange.send(poll))
                assertEquals(ok, exchange.send(poll))
                done
            } else {
                assertEquals("call", request.string("kind"))
                assertEquals(capability, request.string("capability"))
                assertEquals("""{"pages":25}""", request.string("payload"))
                assertEquals(setOf("title"), settings.keys)
                assertEquals("操作系统", settings.string("title"))
                assertEquals(ok, exchange.send(emit))
                Text("推荐《操作系统》")
            }
        }
        assertEquals(done, runtime.run(planner))
        assertEquals(listOf(0, 1), depths)
        assertEquals("1", data().get(planner.digest, "count"))
        assertNull(data().poll(library.digest, planner.digest, capability, "reading"))
        shelf.clearData(planner)
        assertEmpty()
        assertTrue(shelf.load().config(planner).sources.getValue(capability).matches(library))
    }

    @Test fun deniedProviderStorageCannotBeRecoveredByCatchingTheBridgeFailure() = runBlocking {
        grant()
        val runtime = ServiceRuntime(shelf) { _, depth, exchange ->
            if (depth == 0) {
                assertEquals(ok, exchange.send(update))
                assertTrue(exchange.send(call).contains("service_failed"))
                assertTrue(exchange.send(get).contains("aborted"))
            } else {
                // The caller has storage permission. The provider only has local.events.
                assertEquals(ok, exchange.send(emit))
                assertTrue(exchange.send(update).contains("rejected"))
            }
            done
        }
        assertEquals(Failure.SERVICE, runtime.run(planner))
        assertEmpty()
    }

    @Test fun malformedRequestsOrForgedIdentitiesRejectAllEarlierWrites() = runBlocking {
        grant()
        val bad = listOf(
            """{"op":"get","key":"count","digest":"${library.digest}"}""",
            """{"op":"call","capability":"demo.books.read@2","payload":"test"}""",
            """{"op":"call","capability":"demo.books.read@1","payload":"","provider":"demo.library"}""",
            """{"op":"emit","topic":"reading","value":"no caller"}""",
            """{"op":"poll","capability":"other.events@1","topic":"reading"}""",
            """{"op":"remove","key":"../key"}""",
            """{"op":"get","op":"remove","key":"count"}""",
            """{"op":"set","key":"count","value":"${"文".repeat(683)}"}""",
            """{"op":"set","key":"count","value":"\ud800"}""",
            """{"op":"unknown"}""",
        ).map { it.encodeToByteArray() } + listOf(byteArrayOf(-1), ByteArray(0), ByteArray(MESSAGE_LIMIT + 1))
        for ((index, request) in bad.withIndex()) {
            val runtime = ServiceRuntime(shelf) { _, depth, exchange ->
                assertEquals(0, depth)
                assertEquals(ok, exchange.send(update))
                assertTrue("request $index", exchange(request).decodeToString().contains("rejected"))
                done
            }
            assertEquals("request $index", Failure.SERVICE, runtime.run(planner))
            assertEmpty()
        }
    }

    @Test fun failedNestedCallAndFailedTopLevelBothRestoreConsumedEvents() = runBlocking {
        grant()
        data().apply {
            emit(library.digest, planner.digest, capability, "reading", "before")
            commit()
        }
        for (failedDepth in 0..1) {
            val runtime = ServiceRuntime(shelf) { _, depth, exchange ->
                if (depth == 0) {
                    assertEquals(ok, exchange.send(update))
                    assertTrue(exchange.send(poll).contains("before"))
                    exchange.send(call)
                } else {
                    assertEquals(ok, exchange.send(emit))
                }
                if (depth == failedDepth) Failure.TIMEOUT else done
            }
            assertEquals(Failure.TIMEOUT, runtime.run(planner))
            val tx = data()
            assertNull(tx.get(planner.digest, "count"))
            assertEquals("before", tx.poll(library.digest, planner.digest, capability, "reading"))
            assertNull(tx.poll(library.digest, planner.digest, capability, "reading"))
        }
    }

    @Test fun disableRevokeOrReinstallCannotReuseOldAuthorizationOrPendingEvents() = runBlocking {
        grant()
        val blocked = ServiceRuntime(shelf, neverRun)
        val disabled = shelf.toggle(library).byId.getValue(library.spec.id)
        assertEquals(Failure.SOURCE, blocked.run(planner))
        shelf.toggle(disabled)
        val runtime = ServiceRuntime(shelf) { _, depth, exchange ->
            if (depth == 0) exchange.send(call) else assertEquals(ok, exchange.send(emit))
            done
        }
        assertEquals(done, runtime.run(planner))
        assertEquals("25", data().poll(library.digest, planner.digest, capability, "reading"))
        shelf.select(planner, capability, null)
        assertEquals(Failure.SOURCE, blocked.run(planner))
        assertEmpty()
        for (damaged in listOf(false, true)) {
            grant()
            assertEquals(done, runtime.run(planner))
            if (damaged) File(dir.root, library.fileName).writeText("broken")
            shelf.remove(library.fileName)
            assertEquals(library, install("demo.library"))
            assertFalse(capability in shelf.load().config(planner).sources)
            assertEquals(Failure.SOURCE, blocked.run(planner))
            assertEmpty()
        }
    }

    @Test fun disablingAndImmediatelyReenablingDuringExecutionInvalidatesTheSnapshot() = runBlocking {
        grant()
        val runtime = ServiceRuntime(shelf) { _, _, exchange ->
            assertEquals(ok, exchange.send(update))
            val disabled = shelf.toggle(library).byId.getValue(library.spec.id)
            shelf.toggle(disabled)
            done
        }
        assertTrue(runtime.run(planner) is Failure)
        assertEmpty()
    }

    @Test fun maximumEscapedValuesSurviveStorageAndEventRoundTrip() = runBlocking {
        grant()
        val value = "\n".repeat(2048)
        val response = """{"ok":true,"value":${quoteJson(value)}}"""
        val writer = ServiceRuntime(shelf) { _, depth, exchange ->
            if (depth == 0) {
                assertEquals(ok, exchange.send("""{"op":"set","key":"count","value":${quoteJson(value)}}"""))
                assertTrue(exchange.send(call).startsWith("""{"ok":true,"value":"""))
                done
            } else {
                assertEquals(ok, exchange.send("""{"op":"emit","topic":"reading","value":${quoteJson(value)}}"""))
                Text("\\".repeat(4096))
            }
        }
        assertEquals(done, writer.run(planner))
        val reader = ServiceRuntime(ExtensionShelf(dir.root)) { _, _, exchange ->
            assertEquals(response, exchange.send(get))
            assertEquals(response, exchange.send(poll))
            assertEquals(ok, exchange.send(poll))
            done
        }
        assertEquals(done, reader.run(planner))
    }

    @Test fun revokeBlocksInFlightReadsAndNestedReplies() = runBlocking {
        for (duringCall in listOf(false, true)) {
            grant()
            data().apply {
                emit(library.digest, planner.digest, capability, "reading", "private")
                commit()
            }
            val runtime = ServiceRuntime(shelf) { _, depth, exchange ->
                if (depth > 0) {
                    shelf.select(planner, capability, null)
                    Text("private")
                } else {
                    if (!duringCall) shelf.select(planner, capability, null)
                    assertEquals("""{"ok":false,"error":"aborted"}""", exchange.send(if (duringCall) call else poll))
                    done
                }
            }
            assertEquals(Failure.SOURCE, runtime.run(planner))
            assertEmpty()
        }
    }

    @Test fun damagedStoreAllowsRevocationButNeverANewGrantUntilRecovery() {
        grant()
        val file = File(dir.root, "services-v1.bin")
        file.writeText("broken")
        val revoked = shelf.select(planner, capability, null)
        assertTrue(revoked.needsStoreRecovery)
        assertTrue(shelf.load().config(planner).sources.isEmpty())
        assertThrows(ServiceStore.Damaged::class.java) { grant() }
        assertEquals("broken", file.readText())
        assertFalse(shelf.resetDamagedData().needsStoreRecovery)
        grant()
        assertNull(shelf.load().missingSource(planner))
    }

    @Test fun failedGrantWritePreservesOldQueueAndRegrantSkipsOrphanedEvents() {
        grant()
        fun enqueue() = data().apply {
            emit(library.digest, planner.digest, capability, "reading", "old")
            commit()
        }
        enqueue()
        // A directory at the temp path prevents publishing the new config.
        assertTrue(File(dir.root, "config.pending").mkdir())
        assertTrue(runCatching { shelf.select(planner, capability, null) }.exceptionOrNull() is java.io.IOException)
        assertTrue(shelf.load().config(planner).sources.getValue(capability).matches(library))
        assertEquals("old", data().poll(library.digest, planner.digest, capability, "reading"))
        shelf.select(planner, capability, null)
        enqueue() // Simulate an interrupted cleanup after a committed revocation.
        grant()
        assertEmpty()
    }

    @Test fun cancellationInsideProviderRollsBackBothParticipantsAndAllowsAnotherRun() = runBlocking {
        grant()
        val pending = CompletableDeferred<Unit>()
        val runtime = ServiceRuntime(shelf) { _, depth, exchange ->
            if (depth == 0) {
                assertEquals(ok, exchange.send(update))
                exchange.send(call)
                done
            } else {
                assertEquals(ok, exchange.send(emit))
                pending.complete(Unit)
                awaitCancellation()
            }
        }
        withTimeout(5_000L) {
            val job = launch { runtime.run(planner) }
            pending.await()
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
        }
        assertEmpty()
        assertEquals(done, ServiceRuntime(shelf) { _, _, _ -> done }.run(planner))
    }
}
