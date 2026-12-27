package com.sh1roko.sdjupocket.modules

import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.ui.screen.Destination
import org.junit.Assert.*
import org.junit.Test

class BuiltinsTest {
    private val initial = ModuleSnapshot()

    @Test fun registeredContentDisappearsWithItsOwner() {
        assertNotNull(initial.detail(Destination.Notices))
        assertNotNull(initial.summary(OverviewItem.Clock))
        assertNotNull(initial.tabContent("Schedule"))
        assertNull(initial.changed(Builtin.Notice, false).detail(Destination.Notices))
        assertNull(initial.changed(Builtin.Clock, false).summary(OverviewItem.Clock))
        assertNull(initial.changed(Builtin.ScheduleData, false).tabContent("Schedule"))
    }

    @Test fun defaultNavigationPreservesLegacyOrderingAndNames() {
        val oldTabs = listOf("Overview", "Study", "Payment", "Schedule", "More")
        assertEquals(oldTabs, initial.tabs.map { it.legacy })
        assertEquals(OverviewItem.entries.map { it.id }, initial.cards.map { it.legacy })
        assertEquals(listOf("学校事务", "生活服务", "个性化", "账号与应用"), initial.more.keys.toList())
        assertEquals(
            listOf("ExamsAndGrades", "TrainingPlan", "Notices", "Seats", "Electricity", "Card", "CampusMap",
                "Station", "Appearance", "OverviewSettings", "Modules", "Plugins", "Reminders", "Widgets", "Account", "Backup", "Security", "About"),
            initial.more.values.flatten().map { it.destination.name },
        )
        for (name in oldTabs) {
            assertEquals(name, initial.resolveTab(name))
            assertEquals(name, initial.resolveTab(checkNotNull(initial.tabId(name))))
        }
        for (target in Destination.entries) {
            assertEquals(target, initial.resolveDestination(target.name))
            assertEquals(target, initial.resolveDestination(initial.destinationId(target)))
        }
        for (card in OverviewItem.entries) {
            assertEquals(card, initial.resolveCard(card.id))
            assertEquals(card, initial.resolveCard(initial.cardId(card)))
        }
        for (action in initial.actions) {
            assertEquals(action.legacy, initial.resolveAction(action.id)?.name)
        }
        assertNull(initial.resolveAction("Account"))
        assertNull(initial.resolveAction("official.notice/inbox"))
        assertNull(initial.resolveCard("unknown"))
        assertNull(initial.resolveDestination("unknown"))
        assertFalse(initial.allowsTab("unknown"))
    }

    @Test fun disablingAViewLeavesReadConsumersAlone() {
        val withoutView = initial.changed(Builtin.ScheduleView, false)
        assertTrue(withoutView.allows(OverviewItem.Schedule))
        assertFalse(withoutView.allowsTab("Schedule"))
        assertFalse(withoutView.allows(Destination.ScheduleRules))
        assertNull(withoutView.resolveAction("official.schedule.view/open-calendar"))
        val bothOff = withoutView.changed(Builtin.ScheduleData, false)
        assertFalse(bothOff.allows(OverviewItem.Schedule))
        assertEquals(emptyList<Builtin>(), bothOff.affected(Builtin.ScheduleData, true))
        assertFalse(bothOff.changed(Builtin.ScheduleData, true).enabled(Builtin.ScheduleView))
    }

    @Test fun transitiveEffectsAreReversibleAndPreviewDoesNotMutateCurrentGeneration() {
        assertEquals(listOf(Builtin.ScheduleView), initial.affected(Builtin.ScheduleData, false))
        assertTrue(initial.allowsTab("Schedule"))
        val disabled = initial.changed(Builtin.ScheduleData, false)
        assertFalse(disabled.allowsTab("Schedule"))
        assertEquals(setOf(Builtin.ScheduleData.id), disabled.disabled)
        val restarted = ModuleSnapshot(disabled.disabled)
        assertEquals(listOf(Builtin.ScheduleData), restarted.blockers(Builtin.ScheduleView))
        assertEquals(listOf(Builtin.ScheduleData), restarted.affected(Builtin.ScheduleView, true))
        val restored = restarted.changed(Builtin.ScheduleView, true)
        assertEquals(initial.tabs, restored.tabs)
        assertEquals(initial.cards, restored.cards)
        assertNotSame(initial, restored)
    }

    @Test fun everyDisabledContributionDisappearsIncludingStaleShortcuts() {
        for (module in Builtin.entries - Builtin.Host) {
            val next = initial.changed(module, false)
            assertTrue(next.tabs.none { it.owner == module })
            assertTrue(next.cards.none { it.owner == module })
            assertTrue(next.actions.none { it.owner == module })
            module.actions.forEach { assertNull(next.resolveAction(it.id)) }
            module.pages.forEach {
                assertNull(next.resolveDestination(it.id))
                assertNull(next.resolveTab(it.id))
                assertFalse(next.more.values.flatten().any { row -> row.destination.name == it.legacy })
            }
            module.cards.forEach { assertNull(next.resolveCard(it.id)) }
            assertEquals(initial.more, next.changed(module, true).more)
        }
    }

    @Test fun recoveryAndAccountDoNotDisappearEvenWithMalformedState() {
        val persisted = Builtin.entries.mapTo(mutableSetOf()) { it.id }
        val restored = ModuleSnapshot(persisted)
        persisted.clear()
        assertTrue(restored.changed(Builtin.Host, false).enabled(Builtin.Host))
        assertEquals(listOf("Overview", "More"), restored.tabs.map { it.legacy })
        assertEquals(listOf("个性化", "账号与应用"), restored.more.keys.toList())
        assertTrue(restored.allows(Destination.Account))
        assertTrue(restored.allows(Destination.StudyAccount))
        assertTrue(restored.allows(Destination.Security))
        assertTrue(restored.allows(Destination.Modules))
        assertTrue(restored.cards.isEmpty())
    }

    @Test fun aliasesCannotCollideWithOtherKeys() {
        val page = initial.tabs.first()
        for (invalid in listOf(page, page.copy(id = "sample.home"), page.copy(id = "Overview", legacy = "extra"))) {
            assertThrows(IllegalArgumentException::class.java) { contributionIndex(listOf(page, invalid)) }
        }
    }
}
