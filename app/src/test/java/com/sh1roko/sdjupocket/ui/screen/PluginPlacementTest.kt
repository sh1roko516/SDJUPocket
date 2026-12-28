package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.data.local.OverviewLayout
import com.sh1roko.sdjupocket.extensions.InstalledPlugin
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginExample
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.extensions.SavedCardPreferences
import com.sh1roko.sdjupocket.workspace.Workspace
import com.sh1roko.sdjupocket.workspace.WorkspaceCard
import com.sh1roko.sdjupocket.workspace.WorkspaceCodec
import com.sh1roko.sdjupocket.workspace.WorkspaceState
import com.sh1roko.sdjupocket.workspace.WorkspaceStore
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class PluginPlacementTest {
    private val note = PluginExample.Note
    private val pkg = note.preview(checkNotNull(javaClass.getResourceAsStream("/${note.path}")).use(PluginCodec::read))
    private val installed = InstalledPlugin(pkg, enabled = true, grants = emptySet(), canRollback = false)
    private val catalog = PluginState(listOf(installed))
    private var current = true
    private val surface = PluginSurface(catalog) { current }
    private val card = pkg.cards.single()
    private val binding = surface.cards.getValue(card.id)
    private val plan = WorkspaceState.migrate().active
    private val other = plan.duplicate("另一个方案")
    private val memo = SavedCardPreferences(
        installed.settingsOrigin, checkNotNull(card.settings).save(mapOf("memo" to "合成便签")),
    )
    private val hidden = WorkspaceCard(UUID.randomUUID().toString(), card.id, visible = false, preferences = memo)
    private fun state(workspace: Workspace = plan) = WorkspaceState(workspace.id, listOf(workspace, other))
    private fun prompt(before: WorkspaceState) = PlacementPrompt(before, binding, before.active.pluginSlot(card.id))

    @Test fun addToFirstPositionOnceAndPreserveOtherPlans() {
        val before = state()
        assertEquals(Placement.Add, before.active.pluginSlot(card.id).action)
        val after = prompt(before).applyTo(before, surface)
        assertEquals(plan.revision + 1, after.active.revision)
        assertEquals(card.id, after.active.cards.first().type)
        assertEquals(plan.cards, after.active.cards.drop(1))
        assertSame(other, after.workspaces.last())
        assertEquals(after, WorkspaceCodec.decodeBackup(WorkspaceCodec.encode(after)))
        val next = after.active.pluginSlot(card.id)
        assertEquals(Placement.Visible, next.action)
        assertSame(after.active.cards.first(), next.existing)
        assertThrows(IllegalArgumentException::class.java) { prompt(after).applyTo(after, surface) }
    }

    @Test fun restoreEvenAtCapacityKeepingTheSamePreferencesAndOrder() {
        val full = List(Workspace.MAX_CARDS) { plan.cards.first().copy(instance = UUID.randomUUID().toString()) }
        val before = state(plan.copy(cards = full.toMutableList().apply { set(12, hidden) }))
        val request = prompt(before)
        assertEquals(Placement.Restore, before.active.pluginSlot(card.id).action)
        val result = request.applyTo(before, surface)
        assertEquals(hidden.copy(visible = true), result.active.cards[12])
        assertEquals(before.active.cards.size, result.active.cards.size)
        assertEquals(result, WorkspaceCodec.decode(WorkspaceCodec.encode(result)))
        assertFalse(WorkspaceCodec.exportTemplate(result.active).contains("合成便签"))
        assertEquals(Placement.Full, plan.copy(cards = full).pluginSlot(card.id).action)
    }

    @Test fun preferVisibleInstancesAndNeverOverwriteUnsupportedOrExhaustedSlots() {
        val visible = hidden.copy(instance = UUID.randomUUID().toString(), visible = true)
        val future = hidden.copy(configVersion = 2, preferences = null)
        val duplicate = plan.copy(cards = listOf(hidden, visible))
        assertSame(visible, duplicate.pluginSlot(card.id).existing)
        assertEquals(Placement.Unsupported, plan.copy(cards = listOf(future)).pluginSlot(card.id).action)
        assertEquals(Placement.RevisionLimit, plan.copy(revision = Long.MAX_VALUE - 1).pluginSlot(card.id).action)
    }

    @Test fun viewingFromADuplicateFollowsItsOwnInstanceWhenStillVisibleAndCompatible() {
        val first = hidden.copy(visible = true, preferences = null)
        val second = hidden.copy(instance = UUID.randomUUID().toString(), visible = true)
        fun locate(origin: WorkspaceCard) = plan.copy(cards = listOf(first, origin))
            .pluginSlot(card.id, second.instance).existing
        assertSame(second, locate(second))
        assertSame(first, locate(second.copy(visible = false)))
        assertSame(first, locate(second.copy(instance = UUID.randomUUID().toString())))
        assertSame(first, locate(second.copy(configVersion = 2, preferences = null)))
        assertSame(first, locate(second.copy(type = "community.other/test", preferences = null)))
        val both = listOf(first, second).map { it.copy(configVersion = 2, preferences = null) }
        assertEquals(Placement.Unsupported, plan.copy(cards = both).pluginSlot(card.id).action)
    }

    @Test fun noAutomaticChoiceBetweenSeveralHiddenNotesAndNoPrivateTextInPrompts() {
        val both = plan.copy(cards = listOf(hidden, hidden.copy(instance = UUID.randomUUID().toString())))
        assertEquals(Placement.MultipleHidden, both.pluginSlot(card.id).action)
        val before = state(both)
        assertThrows(IllegalArgumentException::class.java) { prompt(before).applyTo(before, surface) }
        val single = state(plan.copy(cards = listOf(hidden)))
        assertFalse(prompt(single).message.contains("合成便签"))
    }

    @Test fun equalCardTitlesHaveDifferentLabelsAndConfirmations() {
        val copies = listOf(card, card.copy(id = "community.quicknote/copy"), card.copy(
            id = "community.quicknote/extra", title = "${card.title} · copy",
        ))
        val item = installed.copy(pkg = pkg.copy(cards = copies))
        val labels = copies.map { CardBinding(item, it) }
        assertEquals(3, labels.distinctBy { it.title }.size)
        assertEquals(3, labels.distinctBy { PlacementPrompt(state(), it, plan.pluginSlot(it.card.id)).message }.size)
        assertEquals(card.title, binding.title)
    }

    @Test fun pendingActionCannotFollowAChangedPlanAccountOrPackage() {
        val before = state()
        val request = prompt(before)
        for (newPlan in listOf(before.copy(activeId = other.id), state(plan.copy(revision = 2)), before.copy())) {
            assertThrows(IllegalArgumentException::class.java) { request.applyTo(newPlan, surface) }
        }
        for (newState in listOf(
            catalog.copy(paused = true),
            catalog.copy(plugins = emptyList()),
            catalog.copy(plugins = listOf(installed.copy(enabled = false))),
            catalog.copy(plugins = listOf(installed.copy(blocked = true))),
            catalog.copy(plugins = listOf(installed.copy(pkg = pkg.copy(sha256 = "2".repeat(64))))),
        )) {
            assertThrows(IllegalArgumentException::class.java) { request.applyTo(before, PluginSurface(newState) { true }) }
        }
        current = false
        assertThrows(IllegalArgumentException::class.java) { request.applyTo(before, surface) }
    }

    @Test fun concurrentWorkspaceChangeWinsAndCannotBeOverwrittenByTheShortcut() {
        val files = mutableMapOf<String, String>()
        val store = WorkspaceStore({ OverviewLayout() }, files::get, files::set)
        val before = store.snapshot("demo")
        val proposed = prompt(before).applyTo(before, surface)
        val concurrent = before.updateCurrent(before.active.copy(name = "新名称", revision = 2))
        assertTrue(store.replace("demo", before, concurrent))
        assertFalse(store.replace("demo", before, proposed))
        assertEquals(concurrent, WorkspaceStore({ OverviewLayout() }, files::get, files::set).snapshot("demo"))
    }
}
