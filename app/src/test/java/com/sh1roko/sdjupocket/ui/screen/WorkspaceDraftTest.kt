package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewOption
import com.sh1roko.sdjupocket.extensions.*
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.workspace.*
import java.nio.charset.CharacterCodingException
import org.junit.Assert.*
import org.junit.Test

class WorkspaceDraftTest {
    private val initial = WorkspaceState.migrate()
    private val modules = ModuleSnapshot()

    @Test fun saveRevisesOnlyChangedPlansOnceAndPreservesUnavailableTabs() {
        val copy = initial.active.duplicate("考试周")
        val source = WorkspaceState(copy.id, initial.workspaces + copy)
        val selected = source.copy(activeId = initial.activeId)
        assertEquals(selected, WorkspaceDraft(source, selected).commit(modules))
        val week = checkNotNull(modules.tabId("Schedule"))
        val changes = selected.updateCurrent(initial.active.copy(name = "上课日", start = week))
        val committed = WorkspaceDraft(source, changes).commit(ModuleSnapshot(setOf(Builtin.ScheduleData.id)))
        assertEquals(2L, committed.active.revision)
        assertEquals(Workspace.HOME, committed.active.start)
        assertTrue(week in committed.active.tabs)
        assertEquals(copy, committed.workspaces.last())
        assertFalse(WorkspaceDraft(committed).dirty)
        committed.validate()
    }

    @Test fun undoRestoresOnlyTheRemovedInstanceEvenAfterAnotherEdit() {
        val today = WorkspaceCard.create(OverviewItem.Schedule)
        val tomorrow = WorkspaceCard.create(OverviewItem.Schedule, 1)
        val removed = RemovedWorkspaceCard(tomorrow, 1)
        val updated = today.copy(options = today.options.set(OverviewOption.Teacher, true))
        val restored = removed.restore(initial.active.copy(cards = listOf(updated)))
        assertEquals(listOf(updated, tomorrow), restored.cards)
        assertEquals(restored, removed.restore(restored))
    }

    @Test fun smallDraftSurvivesProcessRestartWithAccountAndConflictChecks() {
        val cache = WorkspaceDraftCache()
        assertNull(cache.save("alice", WorkspaceDraft(initial)))
        val draft = WorkspaceDraft(initial, initial.updateCurrent(initial.active.copy(name = "修改")))
        val bytes = requireNotNull(cache.save("alice", draft))
        assertNull(WorkspaceDraftCache().restore("bob", bytes))
        assertEquals(draft, WorkspaceDraftCache().restore("alice", bytes))
    }

    @Test fun largePrivateDraftRotatesWithoutSerializingNotesIntoTheBundle() {
        val many = (1..200).associate { slot ->
            PageCardKey("demo.focus/page.daily", "demo.focus/entry$slot") to SavedCardPreferences(
                SettingsOrigin("demo", "d".repeat(64)),
                CardPreferences(1, (1..8).associate { "field$it" to SettingValue(SettingKind.Text, "提醒".repeat(40)) }),
            )
        }
        val baseline = initial.updateCurrent(initial.active.copy(pageSettings = many))
        assertTrue(WorkspaceCodec.encode(baseline).length < WorkspaceCodec.MAX_BYTES)
        val draft = WorkspaceDraft(baseline, baseline.updateCurrent(baseline.active.copy(name = "重命名")))
        val cache = WorkspaceDraftCache()
        val bytes = requireNotNull(cache.save("alice", draft))
        assertTrue(bytes.size < 64)
        assertNull(cache.restore("bob", bytes))
        assertNull(cache.restore("alice", bytes + 1.toByte()))
        assertSame(draft, cache.restore("alice", bytes))
        assertNull(cache.restore("alice", bytes))
        val expired = requireNotNull(cache.save("alice", draft))
        cache.clear("alice")
        assertNull(cache.restore("alice", expired))
    }

    @Test fun templatePreflightBoundsTheStreamAndRequiresValidUtf8() {
        val raw = WorkspaceCodec.exportTemplate(initial.active).toByteArray()
        val valid = raw + ByteArray(WorkspaceCodec.MAX_TEMPLATE_BYTES - raw.size) { 32 }
        assertEquals(initial.active.name, valid.inputStream().readWorkspaceTemplate().name)
        val oversized = (valid + ByteArray(500)).inputStream()
        assertThrows(IllegalArgumentException::class.java) { oversized.readWorkspaceTemplate() }
        assertEquals(499, oversized.available())
        assertThrows(CharacterCodingException::class.java) {
            (raw + byteArrayOf(-1)).inputStream().readWorkspaceTemplate()
        }
    }
}
