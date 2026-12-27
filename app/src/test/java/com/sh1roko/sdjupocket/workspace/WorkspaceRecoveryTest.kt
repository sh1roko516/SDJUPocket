package com.sh1roko.sdjupocket.workspace

import com.sh1roko.sdjupocket.data.local.OverviewLayout
import java.io.FileNotFoundException
import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceRecoveryTest {
    private val disk = mutableMapOf<String, String>()
    private val key = WorkspaceStore.storageKey("A")
    private val legacy = OverviewLayout.decode("-schedule,clock,card|teacher,seconds,noBalance")
    private var reads = 0
    private var failAt: String? = null

    private fun open() = WorkspaceStore({ legacy.also { reads++ } }, disk::get) { name, text ->
        if (name == failAt) throw IOException("full")
        disk[name] = text
    }

    @Test fun interruptedMigrationAndBothSaveStagesPreserveTheLastPublishedLayout() {
        failAt = key
        val transient = open().snapshot("A")
        assertEquals(WorkspaceState.migrate(legacy), transient)
        assertTrue(disk.isEmpty())

        failAt = null
        val store = open()
        val observed = store.observe("A")
        assertEquals(transient, observed.value)
        assertEquals(transient, WorkspaceCodec.decodeBackup(disk.getValue(key)))
        val copy = transient.active.duplicate("实验周")
        val next = WorkspaceState(copy.id, transient.workspaces + copy)
        for (stage in listOf("$key.previous", key)) {
            failAt = stage
            assertThrows(IOException::class.java) { store.replace("A", transient, next) }
            assertEquals(transient, observed.value)
            assertEquals(transient, open().snapshot("A"))
        }
        failAt = null
        assertTrue(store.replace("A", transient, next))
        assertEquals(next, open().snapshot("A"))
        assertEquals(2, reads)
    }

    @Test fun alternatingDamagedSnapshotsAndOwnersNeverOverwriteAFutureFileOrRepeatMigration() {
        val store = open()
        val initial = store.snapshot("A")
        val copy = initial.active.duplicate("考试周")
        val current = WorkspaceState(copy.id, initial.workspaces + copy)
        assertTrue(store.replace("A", initial, current))
        store.merge("B", current)
        val latest = disk.getValue(key)
        val previous = disk.getValue("$key.previous")
        val future = JSONObject(latest).put("schema", 2).toString()

        fun verify(primary: String, backup: String, expected: WorkspaceState) {
            disk[key] = primary
            disk["$key.previous"] = backup
            val before = disk.toMap()
            val restarted = open()
            assertEquals(expected, restarted.snapshot("A"))
            assertEquals(current, restarted.snapshot("B"))
            assertEquals(expected, restarted.snapshot("A"))
            assertEquals(before, disk)
        }

        verify(future, previous, initial)
        verify(latest, "{", current)
        verify(future, "{", WorkspaceState.migrate())
        verify(future, previous, initial)
        assertEquals(2, reads)
    }

    @Test fun invalidBytesInAnOtherwiseReadableNameMustTriggerPreviousSnapshot() {
        val previous = WorkspaceState.migrate(legacy)
        fun load(read: () -> ByteArray) = WorkspaceStore(
            legacy = { error("not a fresh install") },
            read = { name ->
                if (name == key) WorkspaceStore.load({ true }, read) else WorkspaceCodec.encode(previous)
            },
            write = { _, _ -> error("preserve the damaged file") },
        ).snapshot("A")
        val state = WorkspaceState.migrate()
        val raw = WorkspaceCodec.encode(state.copy(workspaces = listOf(state.active.copy(name = "A#B"))))
        val bytes = raw.toByteArray().also { it[it.indexOf('#'.code.toByte())] = 0xc3.toByte() }
        assertEquals(previous, load { bytes })
        assertEquals(previous, load { throw FileNotFoundException() })
    }
}
