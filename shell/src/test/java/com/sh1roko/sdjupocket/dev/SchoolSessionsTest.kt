package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.dev.ComputeResult.Failure
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SchoolSessionsTest {
    @get:Rule val dir = TemporaryFolder()
    private var now = 10_000L
    private fun sample(id: String) = File(System.getProperty("shell.examples"), "examples/$id.sdplugin")
        .inputStream().use(Preview::read)
    private val adapter by lazy { sample(DEMO_ADAPTER) }
    private val preview by lazy { sample("demo.enrolments") }
    private val plugin get() = preview.entry
    private fun open(digest: String? = adapter.entry.digest) =
        ExtensionShelf(dir.root, digest, clock = { now })
    private val shelf by lazy { open() }
    private fun grant() = shelf.allowQuery(plugin, enrolments, true, shelf.load().school.sessionId)
    private fun status() = open().load().schoolStatus(plugin)

    @Before fun setup() {
        shelf.install(preview)
        shelf.install(adapter)
        shelf.useAccount("a")
        grant()
    }

    @Test fun restartKeepsGrantButSwitchLogoutAndSameAccountSignInRequireNewConsent() {
        assertEquals(SchoolStatus.READY, status())
        val old = shelf.load().school.sessionId
        shelf.useAccount("b")
        assertEquals("b", open().load().school.account)
        assertEquals(SchoolStatus.GRANT, status())
        assertThrows(IllegalArgumentException::class.java) { shelf.allowQuery(plugin, enrolments, true, old) }
        grant()
        shelf.useAccount(null)
        assertEquals(SchoolStatus.SIGN_IN, status())
        shelf.useAccount("a")
        assertEquals(SchoolStatus.GRANT, status())
        assertNotEquals(old, shelf.load().school.sessionId)
        assertThrows(IllegalArgumentException::class.java) { shelf.useAccount("not-a-fixture") }
    }

    @Test fun expirationAndClockRollbackCannotResurrectOldGrants() {
        val start = now
        now += SESSION_DURATION - 1
        assertEquals(SchoolStatus.READY, status())
        now++
        assertTrue(shelf.load().school.expired)
        now = start + 1
        assertEquals(SchoolStatus.SIGN_IN, status())
        shelf.useAccount("a")
        grant()
        now = start
        assertTrue(shelf.load().school.expired)
        now++
        assertEquals(SchoolStatus.SIGN_IN, status())
    }

    @Test fun noWriteOrResultIfSessionChangesBetweenLastReplyAndCommit() = runBlocking {
        for (expired in listOf(true, false)) {
            val result = ServiceRuntime(shelf) { _, _, _ ->
                if (expired) now += SESSION_DURATION else shelf.useAccount("b")
                ComputeResult.Text("must not appear")
            }.run(plugin)
            assertEquals(if (expired) Failure.SCHOOL_EXPIRED else Failure.SCHOOL_DENIED, result)
            shelf.useAccount("a")
            grant()
        }
    }

    @Test fun mismatchedPinAndCorruptRecordBothFailClosed() {
        val untrusted = open("f".repeat(64)).load()
        assertEquals(SchoolStatus.PROVIDER, untrusted.schoolStatus(plugin))
        assertFalse(untrusted.school.granted(plugin, enrolments))
        assertEquals(SchoolStatus.GRANT, status())
        grant()
        val file = File(dir.root, "demo-school-v1.bin")
        val bytes = file.readBytes()
        bytes[15] = (bytes[15].toInt() xor 1).toByte()
        file.writeBytes(bytes)
        assertTrue(shelf.load().school.damaged)
        assertEquals(SchoolStatus.SIGN_IN, status())
        shelf.useAccount("b")
        assertEquals(SchoolStatus.GRANT, status())
    }

    @Test fun disablingOrReinstallingEitherParticipantDoesNotRestoreAccess() {
        for (item in listOf(adapter, preview)) {
            val off = shelf.toggle(item.entry).byId.getValue(item.entry.spec.id)
            shelf.toggle(off)
            assertEquals(SchoolStatus.GRANT, status())
            grant()
            shelf.remove(item.entry.fileName)
            shelf.install(item)
            assertEquals(SchoolStatus.GRANT, status())
            grant()
        }
    }

    @Test fun scopedStorageAndEventsAreSeparateAndClearedTogether() {
        val db = ServiceStore(dir.root)
        val channel = "demo.result@1"
        val ids = listOf(null, "a", "b")
        db.begin().apply {
            ids.forEach { account ->
                val key = storageAddress(plugin.digest, account)
                val recipient = storageAddress(adapter.entry.digest, account)
                set(key, "recent", account ?: "local")
                emit(key, recipient, channel, "latest", account ?: "local")
            }
            commit()
        }
        for (account in ids) {
            val key = storageAddress(plugin.digest, account)
            val recipient = storageAddress(adapter.entry.digest, account)
            assertEquals(account ?: "local", db.begin().get(key, "recent"))
            assertEquals(account ?: "local", db.begin().poll(key, recipient, channel, "latest"))
        }
        shelf.clearData(plugin)
        for (account in ids) {
            val key = storageAddress(plugin.digest, account)
            assertNull(db.begin().get(key, "recent"))
            assertNull(db.begin().poll(key, storageAddress(adapter.entry.digest, account), channel, "latest"))
        }
        assertEquals(SchoolStatus.READY, status())
    }
}
