package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.dev.ComputeResult.Failure
import com.sh1roko.sdjupocket.dev.ComputeResult.Text
import com.sh1roko.sdjupocket.extensions.PluginArchive
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Only the interpreter and remote school are substituted. The archive, grants and transactions are real. */
class SchoolRuntimeTest {
    @get:Rule val dir = TemporaryFolder()
    private lateinit var shelf: ExtensionShelf
    private lateinit var owner: Entry
    private var now = 1_000L
    private val query = """{"op":"query","session":"sdju.jwgl.session@1","operation":"demo.enrolments.read","params":"{\"term\":\"fall\"}"}"""
    private val update = """{"op":"set","key":"attempt","value":"saved"}"""
    private val done = Text("done")
    private val requests = mutableListOf<String>()
    private val response = """{"term":"fall","courses":[]}"""
    private var remote: SchoolTransport = SchoolTransport { _, _, _ -> response }

    private fun example(id: String) = File(System.getProperty("shell.examples"), "examples/$id.sdplugin")
    private fun read(id: String) = example(id).inputStream().use(Preview::read)

    @Before fun prepare() {
        val adapter = read(DEMO_ADAPTER)
        shelf = ExtensionShelf(dir.root, adapterDigest = adapter.entry.digest, clock = { now },
            transport = SchoolTransport { account, operation, params ->
                assertEquals(enrolments.operation, operation)
                assertEquals(mapOf("term" to "fall"), params)
                requests += account
                remote.query(account, operation, params)
            })
        shelf.install(adapter)
        owner = shelf.install(read("demo.enrolments")).byId.getValue("demo.enrolments")
    }

    private fun allow(grant: Boolean = true) {
        shelf.allowQuery(owner, enrolments, grant, shelf.load().school.sessionId)
    }

    private fun signIn() {
        shelf.useAccount("a")
        allow()
    }

    private suspend fun invoke(request: String = query, target: Entry = owner) =
        ServiceRuntime(shelf) { _, _, exchange ->
            val reply = exchange(request.encodeToByteArray()).decodeToString()
            if (reply.contains(""""ok":true""")) {
                assertEquals("""{"ok":true,"value":${quoteJson(response)}}""", reply)
            } else {
                assertTrue(reply.contains(""""ok":false"""))
            }
            done // A guest swallowing a rejected response must still fail the whole invocation.
        }.run(target)

    @Test fun requiresSignInAndExplicitGrantAndNeverLetsOlderPluginsBorrowIt() = runBlocking {
        assertEquals(Failure.SCHOOL_EXPIRED, invoke())
        shelf.useAccount("a")
        assertEquals(Failure.SCHOOL_DENIED, invoke())
        allow()
        val old = shelf.install(read("demo.library")).byId.getValue("demo.library")
        assertTrue(invoke(target = old) in setOf(Failure.SERVICE, Failure.SCHOOL_DENIED))
        assertTrue(requests.isEmpty())
        assertEquals(done, invoke())
        now += SESSION_DURATION + 1
        assertEquals(Failure.SCHOOL_EXPIRED, invoke())
        assertEquals(listOf("a"), requests)
    }

    @Test fun forgedAddressOperationOrIdentityCannotReachTransport() = runBlocking {
        signIn()
        val rejected = listOf(
            query.replace("session@1", "session@2"),
            query.replace("enrolments.read", "enrolments.write"),
            query.replace(""""params":""", """"account":"b","params":"""),
            query.replace(""""params":""", """"provider":"other.school","params":"""),
            query.replace(""""params":""", """"url":"https://other.invalid","params":"""),
            query.replace("""\"term\":\"fall\"""", """\"term\":\"fall\",\"term\":\"spring\""""),
            query.replace("""\"fall\"""", "42"),
        )
        for (message in rejected) {
            assertTrue(message, invoke(message) in setOf(Failure.SCHOOL_DENIED, Failure.SERVICE))
        }
        assertTrue(requests.isEmpty())
        assertEquals(done, invoke())
    }

    @Test fun fourQueriesShareOneLimitAndNextRunGetsANewBudget() = runBlocking {
        signIn()
        val runtime = ServiceRuntime(shelf) { _, _, exchange ->
            repeat(6) { i ->
                val reply = exchange(query.encodeToByteArray()).decodeToString()
                assertTrue(reply.contains(""""ok":${i < 4}"""))
            }
            done
        }
        assertEquals(Failure.LIMIT, runtime.run(owner))
        assertEquals(4, requests.size)
        assertEquals(done, invoke())
        assertEquals(5, requests.size)
    }

    @Test fun failedQueryRollsBackPreviousWriteAndExpiredSessionDropsGrants() = runBlocking {
        // The regular demo intentionally has no storage grant. Install a separate test-only copy.
        val archive = PluginArchive(example("demo.enrolments").readBytes()).files(extension = true)
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            archive.forEach { (name, data) ->
                zip.putNextEntry(ZipEntry(name))
                val text = if (name == "manifest.json") data.replace("demo.enrolments\"", "test.record\"")
                    .replace(""""school.query"""", """"school.query","local.storage"""") else data
                zip.write(text.encodeToByteArray())
                zip.closeEntry()
            }
        }
        owner = shelf.install(Preview.read(bytes.toByteArray().inputStream())).byId.getValue("test.record")
        signIn()
        val runtime = ServiceRuntime(shelf) { _, _, exchange ->
            assertTrue(exchange(update.encodeToByteArray()).decodeToString().contains(""""ok":true"""))
            exchange(query.encodeToByteArray())
            done
        }
        fun saved() = ServiceStore(dir.root).begin().get(storageAddress(owner.digest, "a"), "attempt")
        for ((error, expected) in listOf(
            SchoolError.UNAVAILABLE to Failure.SCHOOL_UNAVAILABLE,
            SchoolError.DENIED to Failure.SCHOOL_DENIED,
            SchoolError.EXPIRED to Failure.SCHOOL_EXPIRED,
        )) {
            remote = SchoolTransport { _, _, _ -> throw SchoolFailure(error) }
            assertEquals(expected, runtime.run(owner))
            assertNull(saved())
        }
        assertNull(shelf.load().school.account)
        remote = SchoolTransport { _, _, _ -> response }
        shelf.useAccount("a")
        assertEquals(Failure.SCHOOL_DENIED, runtime.run(owner))
        allow()
        assertEquals(done, runtime.run(owner))
        assertEquals("saved", saved())
    }

    @Test fun revokeOrAccountSwitchCancelsRunningTransportAndSuppressesLateData() = runBlocking {
        for (switch in listOf(false, true)) {
            signIn()
            val started = CompletableDeferred<Unit>()
            val interrupted = CompletableDeferred<Unit>()
            remote = SchoolTransport { _, _, _ ->
                started.complete(Unit)
                try {
                    awaitCancellation()
                } catch (_: CancellationException) {
                    interrupted.complete(Unit)
                    "private response from previous session"
                }
            }
            val running = async { invoke() }
            withTimeout(3000L) {
                started.await()
                if (switch) shelf.useAccount("b") else allow(false)
                interrupted.await()
                assertEquals(Failure.SCHOOL_DENIED, running.await())
            }
            assertEquals(Failure.SCHOOL_DENIED, invoke())
            remote = SchoolTransport { _, _, _ -> response }
            allow()
            assertEquals(done, invoke())
            assertEquals(if (switch) "b" else "a", requests.last())
        }
    }

    @Test fun callerCancellationStillPropagatesAndKeepsTheGrant() = runBlocking {
        signIn()
        val started = CompletableDeferred<Unit>()
        remote = SchoolTransport { _, _, _ ->
            started.complete(Unit)
            awaitCancellation()
        }
        val running = async { invoke() }
        withTimeout(3000L) {
            started.await()
            running.cancelAndJoin()
        }
        assertTrue(running.isCancelled)
        remote = SchoolTransport { _, _, _ -> response }
        assertEquals(done, invoke())
    }
}
