package com.sh1roko.sdjupocket.workspace

import com.sh1roko.sdjupocket.data.local.OverviewLayout
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class WorkspaceStoreTest {
    @Test fun existingUtf8AccountKeysAreStable() {
        assertEquals("334cf38be2eb3ad6f3719b6b874c12857cf0425a0164090d8e91c7f6a359381f", WorkspaceStore.storageKey("示例账号01"))
    }

    @Test fun catalogIsNeededOnlyForVisibleSupportedExtensions() {
        val home = WorkspaceState.migrate().active
        val card = WorkspaceCard("test", "community.demo/count")
        assertEquals(false, home.usesPlugins())
        assertEquals(true, home.copy(actions = listOf("community.demo/page.agenda")).usesPlugins())
        assertEquals(false, home.copy(actions = listOf("official.notice/open")).usesPlugins())
        assertEquals(false, home.copy(cards = listOf(card.copy(visible = false))).usesPlugins())
        assertEquals(false, home.copy(cards = listOf(card.copy(configVersion = 99))).usesPlugins())
        assertEquals(true, home.copy(cards = home.cards + card).usesPlugins())
    }

    private val disk = mutableMapOf<String, String>()
    private var fail = false
    private fun open() = WorkspaceStore({ OverviewLayout() }, disk::get) { key, text ->
        if (fail && !key.endsWith(".previous")) throw IOException("full")
        disk[key] = text
    }

    @Test fun reloadAndMergeDoNotMixOwners() {
        val store = open()
        val original = store.snapshot("A")
        val copy = original.active.duplicate("上课日")
        val next = WorkspaceState(copy.id, original.workspaces + copy)
        assertTrue(store.replace("A", original, next))
        assertFalse(store.replace("A", original, original))
        assertEquals(original, store.snapshot("B"))
        val other = open()
        assertEquals(next, other.snapshot("A"))
        other.merge("B", next)
        other.merge("B", next)
        assertEquals(next, open().snapshot("B"))
    }

    @Test fun damagedSnapshotUsesPreviousAndDiskFailureDoesNotPublish() {
        val store = open()
        val original = store.snapshot("A")
        val copy = original.active.duplicate("课表")
        val next = WorkspaceState(copy.id, listOf(copy))
        assertTrue(store.replace("A", original, next))
        fail = true
        assertThrows(IOException::class.java) { store.replace("A", next, original) }
        assertEquals(next, store.snapshot("A"))
        val id = WorkspaceStore.storageKey("A")
        disk[id] = "{"
        assertEquals(next, open().snapshot("A"))
        assertEquals("{", disk[id])
        disk["$id.previous"] = "[]"
        assertEquals(original, open().snapshot("A"))
    }
}
