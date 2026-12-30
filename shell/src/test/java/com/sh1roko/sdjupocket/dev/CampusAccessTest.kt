package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.dev.sdju.CampusConnection
import com.sh1roko.sdjupocket.dev.sdju.LoginProblem
import com.sh1roko.sdjupocket.dev.sdju.LoginRequired
import com.sh1roko.sdjupocket.dev.sdju.ProtectedRecords
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CampusAccessTest {
    @get:Rule val dir = TemporaryFolder()
    private fun sample(id: String) = File(System.getProperty("shell.examples"), "examples/$id.sdplugin")
        .inputStream().use(Preview::read)
    private val provider by lazy { sample(DEMO_ADAPTER) }
    private val live by lazy { sample("schedule.jwgl") }
    private val mock by lazy { sample("schedule.sdju") }
    private val service by lazy { sample("schedule.service") }
    private val source = "schedule.source@1"
    private val current = mutableMapOf<String, String>()
    private var block: CompletableDeferred<Unit>? = null
    private var persisted = 0
    private var expired = false
    private val campus = object : CampusConnection {
        override val records = object : ProtectedRecords {
            // Reversible test double, independent of Android's key store.
            override fun protect(snapshot: ByteArray) = java.util.Base64.getEncoder().encode(snapshot)
            override fun restore(envelope: ByteArray) = java.util.Base64.getDecoder().decode(envelope)
        }
        override suspend fun login(username: String, password: String): (String, String) -> Unit {
            if (password != "test") throw LoginProblem("rejected")
            return { profile, session -> current[session] = profile }
        }
        override fun forgetLogin(session: String) { current.remove(session) }
        override suspend fun week(
            profile: String, session: String, params: Map<String, String>, cacheOnly: Boolean, publish: (() -> Unit) -> Unit,
        ): String {
            check(current[session] == profile)
            if (expired) throw LoginRequired()
            block?.let {
                it.complete(Unit)
                try { awaitCancellation() } finally { publish { persisted++ } }
            }
            publish { persisted++ }
            return "summary"
        }
    }
    private fun open() = ExtensionShelf(dir.root, provider.entry.digest, campus = campus)
    private val shelf by lazy {
        open().apply {
            install(provider)
            install(live)
            install(mock)
            install(service)
        }
    }
    private suspend fun login(user: String) = shelf.loginCampus(shelf.load().revision, user, "test")
    private fun grant() = shelf.allowQuery(live.entry, jwglRead, true, shelf.load().school.sessionId)
    private fun trial() = SourceTrial(service.entry, source, live.entry, shelf.load().revision)
    private val runtime by lazy {
        ServiceRuntime(shelf) { _, depth, exchange ->
            val op = if (depth == 0) """{"op":"call","capability":"schedule.source@1","payload":"{}"}"""
                else """{"op":"query","session":"sdju.jwgl.session@1","operation":"jwgl.schedule.read","params":"{}"}"""
            val reply = exchange(op.encodeToByteArray()).decodeToString()
            if ("summary" in reply) ComputeResult.Text("summary") else ComputeResult.Failure.SERVICE
        }
    }

    @Test fun trialReadsWithoutPublishingAndLogoutCutsOffEveryConsumer() = runBlocking {
        login("first")
        grant()
        val receipt = runtime.trial(trial())
        assertEquals(0, persisted)
        shelf.acceptTrial(receipt, false)
        assertEquals(ComputeResult.Text("summary"), runtime.run(service.entry))
        assertEquals(1, persisted)
        assertEquals(SchoolStatus.READY, open().load().schoolStatus(live.entry))
        expired = true
        assertEquals(ComputeResult.Failure.SCHOOL_REAUTH, runtime.run(service.entry))
        val error = assertThrows(SchoolTrialFailure::class.java) { runBlocking { runtime.trial(trial()) } }
        assertEquals(ComputeResult.Failure.SCHOOL_REAUTH, error.failure)
        assertTrue(shelf.load().school.campus)
        shelf.useAccount(null)
        assertTrue(current.isEmpty())
        assertEquals(ComputeResult.Failure.SCHOOL_EXPIRED, runtime.run(service.entry))
    }

    @Test fun demoAndLiveRequireDifferentGrantsAndCannotBeAppendedToEachOther() = runBlocking {
        shelf.useAccount("a")
        assertThrows(IllegalArgumentException::class.java) { grant() }
        shelf.allowQuery(mock.entry, scheduleRead, true, shelf.load().school.sessionId)
        shelf.acceptTrial(TrialReceipt(SourceTrial(service.entry, source, mock.entry, shelf.load().revision), "mock"), false)
        login("first")
        assertEquals(SchoolStatus.SIGN_IN, shelf.load().schoolStatus(mock.entry))
        assertEquals(SchoolStatus.GRANT, shelf.load().schoolStatus(live.entry))
        grant()
        val receipt = runtime.trial(trial())
        assertThrows(IllegalArgumentException::class.java) { shelf.acceptTrial(receipt, true) }
        shelf.acceptTrial(receipt, false)
        assertEquals(ComputeResult.Text("summary"), runtime.run(service.entry))
        shelf.useAccount("b")
        assertEquals(SchoolStatus.SIGN_IN, shelf.load().schoolStatus(live.entry))
        assertEquals(SchoolStatus.GRANT, shelf.load().schoolStatus(mock.entry))
    }

    @Test fun failedLoginKeepsOldGrantAndCachedRulesAreScopedAndErasable() = runBlocking {
        login("first")
        grant()
        val old = shelf.load().school
        val profile = requireNotNull(old.account)
        val address = storageAddress(service.entry.digest, profile)
        ServiceStore(dir.root, campus.records).begin().apply { set(address, "rules", "saved"); commit() }
        assertThrows(LoginProblem::class.java) {
            runBlocking { shelf.loginCampus(shelf.load().revision, "second", "wrong") }
        }
        assertEquals(old, shelf.load().school)
        assertEquals(SchoolStatus.READY, shelf.load().schoolStatus(live.entry))
        val other = login("second")
        assertFalse(current.containsKey(old.sessionId))
        assertNotEquals(profile, other.school.account)
        assertEquals(SchoolStatus.GRANT, other.schoolStatus(live.entry))
        val otherKey = storageAddress(service.entry.digest, other.school.account)
        assertNull(ServiceStore(dir.root, campus.records).begin().get(otherKey, "rules"))
        assertEquals(profile, login("first").school.account)
        assertEquals("saved", ServiceStore(dir.root, campus.records).begin().get(address, "rules"))
        shelf.useAccount(null)
        shelf.clearData(service.entry)
        assertNull(ServiceStore(dir.root, campus.records).begin().get(address, "rules"))
    }

    @Test fun fixedLocalAndCampusSemestersAllowReplacementButRejectMixedSelection() = runBlocking {
        val local = sample("schedule.local")
        shelf.install(local)
        login("first")
        grant()
        fun choose(item: Preview, append: Boolean) {
            val trial = SourceTrial(service.entry, source, item.entry, shelf.load().revision)
            shelf.acceptTrial(TrialReceipt(trial, "ok"), append)
        }
        choose(local, false)
        assertThrows(IllegalArgumentException::class.java) { choose(live, true) }
        choose(live, false)
        assertThrows(IllegalArgumentException::class.java) { choose(local, true) }
        choose(local, false)
    }

    @Test fun firstCampusLoginProtectsOldRulesAndEverySubsequentWriteIncludingPendingFiles() = runBlocking {
        val previous = "a".repeat(64)
        val receiver = "b".repeat(64)
        val file = File(dir.root, "services-v1.bin")
        val pending = File(dir.root, "services-v1.pending")
        val legacy = ServiceStore(dir.root)
        // Install the examples before seeding the legacy event queue.
        shelf.load()
        legacy.begin().apply {
            set(previous, "rules0", "old-rule")
            emit(previous, receiver, source, "news", "old-event")
            commit()
        }
        assertTrue(file.readText(Charsets.ISO_8859_1).contains("old-rule"))
        val profile = requireNotNull(login("first").school.account)
        val store = ServiceStore(dir.root, campus.records)
        assertEquals(2, file.inputStream().buffered().use { java.io.DataInputStream(it).readInt() })
        assertFalse(file.readText(Charsets.ISO_8859_1).contains("old-rule"))
        store.transferRules(previous, service.entry.digest)
        val scoped = storageAddress(service.entry.digest, profile)
        store.begin().apply {
            assertEquals("old-rule", get(service.entry.digest, "rules0"))
            assertNull(get(previous, "rules0"))
            assertEquals("old-event", poll(previous, receiver, source, "news"))
            set(scoped, "cache0", "private-lesson")
            commit()
        }
        assertFalse(file.readText(Charsets.ISO_8859_1).contains("private-lesson"))
        assertThrows(java.io.IOException::class.java) { legacy.begin() }
        val original = file.readBytes()
        val tx = store.begin()
        tx.set(scoped, "cache0", "new-lesson")
        assertThrows(IllegalStateException::class.java) {
            tx.commit {
                if (pending.exists()) {
                    assertFalse(pending.readText(Charsets.ISO_8859_1).contains("new-lesson"))
                    false
                } else true
            }
        }
        assertFalse(pending.exists())
        assertArrayEquals(original, file.readBytes())
        assertEquals("private-lesson", store.begin().get(scoped, "cache0"))
        file.writeBytes(original.copyOf(5))
        assertTrue(store.isDamaged())
        store.resetDamaged()
        assertFalse(store.isDamaged())
        assertNull(store.begin().get(scoped, "cache0"))
        assertThrows(java.io.IOException::class.java) { legacy.begin() }
        Unit
    }

    @Test fun revokingAQueryStopsPendingCachePublication() = runBlocking {
        login("first")
        grant()
        shelf.acceptTrial(runtime.trial(trial()), false)
        val waiting = CompletableDeferred<Unit>()
        block = waiting
        val call = async { runtime.run(service.entry) }
        kotlinx.coroutines.withTimeout(5_000) { waiting.await() }
        shelf.allowQuery(live.entry, jwglRead, false, shelf.load().school.sessionId)
        assertEquals(ComputeResult.Failure.SCHOOL_DENIED, call.await())
        assertEquals(0, persisted)
    }

    @Test fun campusBackupsMatchTheAuthenticatedStudentAcrossInstallationSeeds() = runBlocking {
        val interpreter = ServiceInterpreter { input, _, _ ->
            if (input.preferences.decodeToString().contains("profile-specific"))
                ComputeResult.Text("""{"total":0,"added":0,"skipped":0}""")
            else ComputeResult.Text("profile-specific")
        }
        val entry = service.entry
        val password = "example-key".toCharArray()
        val first = PluginBackup(shelf, interpreter, entry, login("fixture-one").revision, entry.digest)
        assertThrows(AccountMismatch::class.java) { runBlocking { first.export("other", password) } }
        val archive = first.export("fixture-one", password)
        val other = PluginBackup(shelf, interpreter, entry, login("fixture-two").revision, entry.digest)
        assertThrows(BackupUnreadable::class.java) { runBlocking { other.preview("fixture-two", password, archive) } }
        val fresh = ExtensionShelf(dir.newFolder(), provider.entry.digest, campus = campus)
        fresh.install(provider)
        fresh.install(service)
        val session = fresh.loginCampus(fresh.load().revision, "fixture-one", "test")
        val backup = PluginBackup(fresh, interpreter, entry, session.revision, entry.digest)
        assertEquals(0, backup.preview("fixture-one", password, archive).added)
    }
}
