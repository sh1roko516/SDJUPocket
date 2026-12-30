package com.sh1roko.sdjupocket.workspace

import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewLayout
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

class StarterLayoutTest {
    private val disk = mutableMapOf<String, String>()
    private fun store(legacy: OverviewLayout = OverviewLayout()) =
        WorkspaceStore({ legacy }, disk::get) { key, data -> disk[key] = data }
    private val minimal = StarterLayout(setOf(OverviewItem.Clock), setOf("unknown.plugin/entry"))
    private val empty = StarterLayout(emptySet(), emptySet())

    @Test fun keepsRequiredPagesAndHiddenInstancesAcrossRestart() {
        val first = store().open("first", minimal)
        assertEquals(StarterResult.Applied, first.result)
        val active = first.flow.value.active
        assertEquals(listOf(Workspace.HOME, Workspace.MORE), active.tabs)
        assertEquals(OverviewItem.entries.size, active.cards.size)
        assertEquals(OverviewItem.Clock, active.cards.single { it.visible }.item)
        val again = store().open("first", empty)
        assertEquals(StarterResult.Existing, again.result)
        assertEquals(active, again.flow.value.active)
        assertEquals(WorkspaceState.migrate(), store().open("second", null).flow.value)
    }

    @Test fun aSecondWindowCannotCustomizeAnAlreadyOpenedFactoryLayout() {
        val store = store()
        val regular = store.observe("a")
        val other = store.open("a", empty)
        assertEquals(StarterResult.Existing, other.result)
        assertEquals(WorkspaceState.migrate(), regular.value)
        assertEquals(regular.value, other.flow.value)
        assertEquals(StarterResult.Applied, store.open("b", empty).result)
        assertEquals(0, store.snapshot("b").active.cards.count { it.visible })
    }

    @Test fun honorsPreviousLegacyAndFutureData() {
        val legacy = OverviewLayout(hidden = setOf(OverviewItem.Exams))
        val current = store(legacy).open("a", minimal)
        assertEquals(StarterResult.Existing, current.result)
        assertEquals(WorkspaceState.migrate(legacy), current.flow.value)
        val key = WorkspaceStore.storageKey("b")
        disk["$key.previous"] = WorkspaceCodec.encode(current.flow.value)
        assertEquals(current.flow.value, store().open("b", minimal).flow.value)
        disk[key] = "future"
        assertEquals(StarterResult.Existing, store().open("b", empty).result)
        assertEquals("future", disk[key])
    }

    @Test fun newLayoutReportsWriteFailureWithoutLosingTheInMemoryChoice() {
        val store = WorkspaceStore({ OverviewLayout() }, { null }) { _, _ -> throw IOException() }
        val opening = store.open("a", minimal)
        assertEquals(StarterResult.MemoryOnly, opening.result)
        assertEquals(minimal.create(), opening.flow.value)
    }
}
