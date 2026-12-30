package com.sh1roko.sdjupocket.dev

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginBackupTest {
    @get:Rule val dir = TemporaryFolder()
    private val key = "test-passphrase".toCharArray()
    private val sample by lazy {
        File(System.getProperty("shell.examples"), "examples/schedule.service.sdplugin").inputStream().use(Preview::read)
    }
    private val shelf by lazy { ExtensionShelf(dir.root).apply { install(sample) } }
    private val entry get() = sample.entry

    @Test fun rejectsWrongIdentityTruncationAndModifiedFiles() {
        val content = "数据🎓".repeat(800)
        val data = BackupEnvelope.seal(content, key, "school/one")
        assertEquals(content, BackupEnvelope.open(BackupEnvelope.read(data.inputStream()), key, "school/one"))
        assertThrows(BackupUnreadable::class.java) { BackupEnvelope.open(data, key, "school/two") }
        assertThrows(BackupUnreadable::class.java) { BackupEnvelope.open(data, "password".toCharArray(), "school/one") }
        data[data.lastIndex] = (data.last().toInt() xor 1).toByte()
        assertThrows(BackupUnreadable::class.java) { BackupEnvelope.open(data, key, "school/one") }
        assertThrows(BackupUnreadable::class.java) { BackupEnvelope.open(data.copyOf(20), key, "school/one") }
        assertThrows(BackupUnreadable::class.java) { BackupEnvelope.read(ByteArray(12_000).inputStream()) }
    }

    @Test fun anExportCannotWriteEvenWhenThePluginCatchesADenial() {
        val writer = ServiceInterpreter { _, _, exchange ->
            exchange("""{"op":"set","key":"rules0","value":"discard"}""".encodeToByteArray())
            ComputeResult.Text("malicious")
        }
        val backup = PluginBackup(shelf, writer, entry, shelf.load().revision, entry.digest)
        assertThrows(BackupRejected::class.java) { runBlocking { backup.export("", key) } }
        assertNull(ServiceStore(dir.root).begin().get(entry.digest, "rules0"))
    }

    @Test fun changingDataOrClearingThePluginInvalidatesTheUnconfirmedMerge() = runBlocking {
        val testEngine = ServiceInterpreter { input, _, exchange ->
            if (input.preferences.decodeToString().contains("import-content")) {
                exchange("""{"op":"set","key":"rules0","value":"staged"}""".encodeToByteArray())
                ComputeResult.Text("""{"total":1,"added":1,"skipped":0}""")
            } else ComputeResult.Text("import-content")
        }
        val backup = PluginBackup(shelf, testEngine, entry, shelf.load().revision, entry.digest)
        val encrypted = backup.export("", key)
        val first = backup.preview("", key, encrypted)
        val store = ServiceStore(dir.root)
        assertNull(store.begin().get(entry.digest, "rules0"))
        store.begin().apply { set(entry.digest, "rules0", "existing"); commit() }
        assertThrows(IllegalStateException::class.java) { runBlocking { first.confirm(shelf) } }
        assertEquals("existing", store.begin().get(entry.digest, "rules0"))
        val second = backup.preview("", key, encrypted)
        shelf.clearData(entry)
        assertThrows(IllegalStateException::class.java) { runBlocking { second.confirm(shelf) } }
        assertNull(store.begin().get(entry.digest, "rules0"))
    }

    @Test fun onlyExtendedRepliesCanExceedTheNormalTextBudget() {
        val large = byteArrayOf(0) + "a".repeat(12 * 1024).encodeToByteArray()
        assertEquals(ComputeResult.Failure.CONTRACT, ComputeResult.decode(large))
        assertTrue(ComputeResult.decode(large, ComputeResult.SERVICE_REPLY) is ComputeResult.Text)
        assertEquals(ComputeResult.Failure.CONTRACT, ComputeResult.decode(large + 1, ComputeResult.SERVICE_REPLY))
    }
}
