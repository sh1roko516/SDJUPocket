package com.sh1roko.sdjupocket.workspace

import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewLayout
import com.sh1roko.sdjupocket.data.local.OverviewOption
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import org.junit.Assert.*
import org.junit.Test

class WorkspaceTest {
    private val initial = WorkspaceState.migrate()
    private val modules = ModuleSnapshot()

    @Test fun legacyOrderVisibilityAndMaskedOptionsMigrateExactlyOnce() {
        val legacy = OverviewLayout.decode("-schedule,clock,card|teacher,chineseClock,clock12,seconds,noBalance")
        val migrated = WorkspaceState.migrate(legacy)
        val plan = migrated.active
        assertEquals(legacy.order, plan.cards.map { it.item })
        assertEquals(legacy.visible, plan.cards.filter { it.visible }.map { it.item })
        assertEquals(modules.tabs.map { it.id }, plan.tabs)
        assertTrue(plan.actions.isEmpty())
        assertEquals("teacher", plan.cards.first().options.encode())
        assertEquals("noBalance", plan.cards[2].options.encode())
        val clock = plan.cards[1].options
        assertFalse(clock[OverviewOption.Seconds])
        assertTrue(clock.set(OverviewOption.ChineseClock, false)[OverviewOption.Seconds])
        assertFalse(clock.set(OverviewOption.ChineseClock, false)[OverviewOption.Hour24])
        assertTrue(plan.cards.drop(3).all { !it.visible && it.options == OverviewOptions() })
        assertEquals(initial.active.id, plan.id)
        assertEquals(initial.active.cards.associate { it.type to it.instance }, plan.cards.associate { it.type to it.instance })
        assertEquals(migrated, WorkspaceState.migrate(legacy))
        assertEquals(migrated, WorkspaceCodec.decode(WorkspaceCodec.encode(migrated)))
        assertThrows(NoSuchElementException::class.java) { OverviewLayout.decode("clock,unknown") }
        assertThrows(IllegalArgumentException::class.java) { OverviewLayout.decode("clock,clock") }
    }

    @Test fun instancesAreIndependentAcrossRemovalSwitchingAndProcessRestart() {
        val clock = WorkspaceCard.create(OverviewItem.Clock)
        val second = WorkspaceCard.create(OverviewItem.Clock).copy(options = clock.options.set(OverviewOption.Seconds, true))
        val today = WorkspaceCard.create(OverviewItem.Schedule)
        val tomorrow = WorkspaceCard.create(OverviewItem.Schedule, 1).copy(
            options = today.options.set(OverviewOption.Teacher, true),
        )
        val plan = initial.active.copy(cards = listOf(clock, today, second, tomorrow))
        val other = plan.duplicate("考试周")
        val state = WorkspaceState(other.id, listOf(plan, other))
        val reloaded = WorkspaceCodec.decode(WorkspaceCodec.encode(state))
        assertEquals(state, reloaded)
        val ids = plan.cards.map { it.instance }
        assertTrue(reloaded.active.cards.none { it.instance in ids })
        val afterRemoval = reloaded.active.copy(cards = reloaded.active.cards.drop(1))
        assertEquals(listOf(0, 1), afterRemoval.cards.filter { it.item == OverviewItem.Schedule }.map { it.offset })
        assertTrue(afterRemoval.cards[1].options[OverviewOption.Seconds])
        assertTrue(afterRemoval.cards.last().options[OverviewOption.Teacher])
        assertEquals(plan, reloaded.copy(activeId = plan.id).active)
    }

    @Test fun referencesKeepTheirPositionsWhenDisabledAndNeverBypassTheCatalog() {
        val placeholder = WorkspaceCard.create(OverviewItem.Clock).copy(type = "example.missing/item", configVersion = 7)
        val installed = setOf(placeholder.type)
        assertFalse(placeholder.available(ModuleSnapshot(), installed))
        assertTrue(placeholder.copy(configVersion = 1).available(ModuleSnapshot(), installed))
        val week = checkNotNull(modules.tabId("Schedule"))
        val plan = initial.active.copy(
            tabs = listOf(Workspace.HOME, week, "example.missing/tab", Workspace.MORE),
            start = week,
            actions = listOf("official.notice/open", "example.missing/open"),
            cards = listOf(placeholder, WorkspaceCard.create(OverviewItem.Schedule, 1)),
        )
        val saved = WorkspaceState(plan.id, listOf(plan))
        val restored = WorkspaceCodec.decode(WorkspaceCodec.encode(saved)).active
        assertEquals(plan, restored)
        val disabled = ModuleSnapshot(setOf(Builtin.Notice.id, Builtin.ScheduleData.id))
        assertEquals(listOf(Workspace.HOME, Workspace.MORE), restored.availableTabs(disabled))
        assertEquals(Workspace.HOME, restored.safeStart(disabled))
        assertThrows(IllegalArgumentException::class.java) { restored.validate(disabled) }
        assertEquals(6, restored.missing(disabled).size)
        assertNull(restored.cards.first().item)
        assertNull(disabled.resolveCard(restored.cards.last().type))
        assertNull(disabled.resolveAction(restored.actions.first()))
        assertEquals(week, restored.safeStart(modules))
        assertEquals(listOf(Workspace.HOME, week, Workspace.MORE), restored.availableTabs(modules))
        assertEquals(3, restored.missing(modules).size)
        assertEquals(OverviewItem.Schedule, modules.resolveCard(restored.cards.last().type))
        assertNotNull(modules.resolveAction(restored.actions.first()))
    }

    @Test fun invalidDraftsAndGlobalIdentityCollisionsCannotBeSaved() {
        val valid = initial.active
        val card = valid.cards.first()
        val invalid = listOf(
            valid.copy(id = "unsafe"),
            valid.copy(name = " "),
            valid.copy(name = "a\nb"),
            valid.copy(name = "a".repeat(Workspace.MAX_NAME_LENGTH + 1)),
            valid.copy(revision = 0),
            valid.copy(tabs = listOf(Workspace.HOME, Workspace.MORE, Workspace.HOME)),
            valid.copy(tabs = valid.tabs - Workspace.MORE),
            valid.copy(tabs = valid.tabs - Workspace.HOME),
            valid.copy(tabs = valid.tabs + "example.extra/tab"),
            valid.copy(start = "example.absent/tab"),
            valid.copy(actions = listOf("Account")),
            valid.copy(actions = listOf("official.notice/open", "official.notice/open")),
            valid.copy(cards = listOf(card, card)),
            valid.copy(cards = listOf(card.copy(instance = "a1"))),
            valid.copy(cards = listOf(card.copy(type = "clock"))),
            valid.copy(cards = listOf(card.copy(offset = 1))),
            valid.copy(cards = listOf(card.copy(options = card.options.set(OverviewOption.Teacher, true)))),
        )
        for (draft in invalid) assertThrows(IllegalArgumentException::class.java) { draft.validate() }
        assertThrows(IllegalArgumentException::class.java) { WorkspaceCard.create(OverviewItem.Schedule, 2) }
        val collision = valid.duplicate("重复").copy(cards = valid.cards)
        assertThrows(IllegalArgumentException::class.java) { initial.copy(workspaces = listOf(valid, collision)).validate() }
        assertThrows(IllegalArgumentException::class.java) { initial.copy(activeId = collision.id).validate() }
    }

    @Test fun untouchedFactoryLayoutDoesNotMaskAnOlderCustomizedMigration() {
        val custom = WorkspaceState.migrate(OverviewLayout.decode("-schedule,clock|seconds"))
        assertEquals(custom, initial.merge(custom))
        assertEquals(custom, custom.merge(initial))
        assertEquals(custom, custom.merge(custom))
    }

    @Test fun backupMergeUsesStableIdsNewerRevisionsAndLocalTies() {
        val old = initial.active.copy(name = "本地", revision = 3)
        val local = WorkspaceState(old.id, listOf(old))
        val newer = old.copy(name = "更新", revision = 4)
        val extra = old.duplicate(old.name)
        val incoming = WorkspaceState(extra.id, listOf(extra, newer))
        val merged = local.merge(incoming)
        assertEquals(listOf(newer, extra), merged.workspaces)
        assertEquals(extra, merged.active)
        assertEquals(merged, merged.merge(incoming))
        val switched = merged.copy(activeId = newer.id)
        assertEquals(switched, switched.merge(incoming))
        assertEquals(merged, merged.merge(local))
        val equal = newer.copy(name = "同版本冲突")
        assertEquals(merged, merged.merge(WorkspaceState(equal.id, listOf(equal))))
        val full = List(WorkspaceState.MAX_WORKSPACES) { old.duplicate("备份 $it") }
        val archive = WorkspaceState(full.first().id, full)
        assertEquals(archive, initial.merge(archive))
        assertThrows(IllegalArgumentException::class.java) { local.merge(archive) }
        assertEquals(old, local.active)
    }
}
