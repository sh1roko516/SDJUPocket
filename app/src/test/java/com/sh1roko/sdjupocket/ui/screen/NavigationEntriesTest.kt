package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.extensions.InstalledPlugin
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginExample
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.school.SchoolService
import com.sh1roko.sdjupocket.school.SchoolServices
import com.sh1roko.sdjupocket.workspace.NavShortcut
import com.sh1roko.sdjupocket.workspace.Workspace
import com.sh1roko.sdjupocket.workspace.WorkspaceState
import org.junit.Assert.*
import org.junit.Test

class NavigationEntriesTest {
    private val modules = ModuleSnapshot()
    private val base = WorkspaceState.migrate().active
    private val pay = NavShortcut.PAYMENT
    private val notice = "official.notice/open"
    private val slot = NavShortcut.newId()
    private val menu = NavShortcut.newId()
    private val temporary = base.copy(
        tabs = base.tabs.map { if (it == pay) slot else it },
        navigation = mapOf(slot to NavShortcut(targets = listOf(pay))),
    )
    private fun Workspace.render(
        surface: PluginSurface = PluginSurface(),
        snapshot: ModuleSnapshot = modules,
        extra: MainTab? = null,
    ): List<BarEntry> {
        validate()
        val tabs = availableTabs(snapshot).map { MainTab.valueOf(checkNotNull(snapshot.resolveTab(it))) }
        return surface.barEntries(this, snapshot, tabs + listOfNotNull(extra))
    }

    @Test fun pageOrderIsIndependentOfShortcutsAndPaymentIsAHostDetailOnly() {
        assertEquals(base.tabs, base.render().map { it.id })
        val entries = temporary.render()
        assertEquals(temporary.tabs, entries.map { it.id })
        val action = entries.filterIsInstance<BarEntry.Action>().single().target as BarTarget.Native
        assertEquals(pay, action.id)
        assertEquals(Destination.QuickPayment, action.destination)
        assertEquals(Builtin.Payment, modules.owner(action.destination))
        assertNull(modules.resolveAction(pay))
        assertFalse(entries.filterIsInstance<BarEntry.Page>().any { it.tab == MainTab.Payment })
        val restricted = ModuleSnapshot(services = SchoolServices(SchoolId.Sdju, setOf(SchoolService.CampusCard)))
        assertFalse(restricted.allows(action.destination))
        assertFalse(temporary.render(snapshot = restricted).any { it.id == slot })
    }

    @Test fun disabledItemsLeaveTheirFolderOnlyIfAnotherTargetRemains() {
        val plan = base.copy(
            tabs = listOf(Workspace.MORE, menu, Workspace.HOME),
            navigation = mapOf(menu to NavShortcut("生活", listOf(pay, notice))),
        )
        val disabled = modules.changed(Builtin.Payment, false)
        val remaining = plan.render(snapshot = disabled)
        assertEquals(listOf(notice), (remaining[1] as BarEntry.Folder).targets.map { it.id })
        val empty = plan.render(snapshot = disabled.changed(Builtin.Notice, false))
        assertEquals(listOf(Workspace.MORE, Workspace.HOME), empty.map { it.id })
        assertEquals(listOf(pay, notice), (plan.render()[1] as BarEntry.Folder).targets.map { it.id })
    }

    @Test fun hiddenPageFromWidgetFitsAFullBarAndDoesNotMutateThePlan() {
        val plan = temporary.copy(
            tabs = listOf(Workspace.HOME, slot, menu, requireNotNull(modules.tabId("Study")), Workspace.MORE),
            navigation = temporary.navigation + (menu to NavShortcut("教务", listOf(notice))),
        )
        val entries = plan.render(extra = MainTab.Schedule)
        assertEquals(5, entries.size)
        assertEquals(MainTab.Schedule, (entries.last() as BarEntry.Page).tab)
        assertEquals(plan.tabs - menu, entries.dropLast(1).map { it.id })
        assertEquals(plan.tabs, plan.render().map { it.id })
    }

    @Test fun pluginActivationAndCurrentCatalogAreRequiredEvenAfterTheMenuWasOpened() {
        val pkg = PluginCodec.parse(requireNotNull(javaClass.getResourceAsStream("/${PluginExample.Week.path}")).use(PluginCodec::read))
        val item = InstalledPlugin(pkg, true, pkg.permissions, false)
        val page = pkg.pages.single().id
        val plan = base.copy(
            tabs = listOf(Workspace.HOME, menu, Workspace.MORE),
            navigation = mapOf(menu to NavShortcut("扩展", listOf(page))),
        )
        var current = true
        fun surface(plugin: InstalledPlugin) = PluginSurface(PluginState(listOf(plugin), false), { modules }) { current }
        val first = surface(item)
        val binding = (plan.render(first)[1] as BarEntry.Folder).targets.single() as BarTarget.Extension
        assertTrue(first.canOpen(binding.page))
        assertFalse(surface(item).canOpen(binding.page))
        assertEquals(2, plan.render(surface(item.copy(grants = emptySet()))).size)
        current = false
        assertFalse(first.canLaunchShortcut(page, modules))
        assertEquals(2, plan.render(first).size)
    }

    @Test fun actionsAreExplicitAndCannotOpenArbitraryDestinations() {
        val surface = PluginSurface()
        for (action in modules.actions) {
            val plan = temporary.copy(navigation = mapOf(slot to NavShortcut(targets = listOf(action.id))))
            val item = plan.render().filterIsInstance<BarEntry.Action>().single().target as BarTarget.Native
            assertEquals(modules.resolveAction(action.id), item.destination)
        }
        for (id in listOf("Notices", "official.card.payment/quick", "host.core/account", "https://example.invalid")) {
            assertFalse(surface.canLaunchShortcut(id, modules))
        }
    }
}
