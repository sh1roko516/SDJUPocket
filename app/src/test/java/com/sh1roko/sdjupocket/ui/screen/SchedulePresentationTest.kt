package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.extensions.InstalledPlugin
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginExample
import com.sh1roko.sdjupocket.extensions.PluginNode
import com.sh1roko.sdjupocket.extensions.PluginSettings
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.extensions.SavedCardPreferences
import com.sh1roko.sdjupocket.extensions.SettingField
import com.sh1roko.sdjupocket.extensions.SettingKind
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.workspace.PageCardKey
import com.sh1roko.sdjupocket.workspace.PagePreference
import com.sh1roko.sdjupocket.workspace.WorkspaceState
import org.junit.Assert.*
import org.junit.Test

class SchedulePresentationTest {
    private val source = System.getProperty("officialWeekPackage")?.let {
        java.io.File(it).inputStream().use(PluginCodec::read)
    } ?: requireNotNull(javaClass.getResourceAsStream("/${PluginExample.Week.path}")).use(PluginCodec::read)
    private val pkg = PluginCodec.parse(source)
    private val plugin = InstalledPlugin(pkg, true, pkg.permissions, false)
    private val page = pkg.pages.single()
    private val plan = WorkspaceState.migrate().active.copy(scheduleView = PagePreference(page.id, plugin.settingsOrigin))
    private var modules = ModuleSnapshot()
    private var current = true

    private fun surface(item: InstalledPlugin = plugin, paused: Boolean = false) =
        PluginSurface(PluginState(listOf(item), paused), { modules }) { current }

    @Test fun onlyAnExplicitChoiceCanReplaceTheGridAndForcedDatesStayNative() {
        val surface = surface()
        assertNull(surface.selectedWeek(plan.copy(scheduleView = null), modules))
        val selected = requireNotNull(surface.selectedWeek(plan, modules))
        assertEquals(plan.scheduleView, selected.preference)
        assertTrue(selected.rows.values.single().showsWeek)
        assertNull(SchedulePresentation(selected, modules, false, true) {}.visible)
        assertSame(selected, SchedulePresentation(selected, modules, false, false) {}.visible)
        assertTrue(SchedulePresentation(null, modules, true, false) {}.waiting)
        assertFalse(SchedulePresentation(null, modules, true, true) {}.waiting)
        assertFalse(SchedulePresentation(null, modules, false, false) {}.waiting)
        current = false
        assertNull(surface.selectedWeek(plan, modules))
    }

    @Test fun removingOrBlockingTheExtensionOrRetiringTheReaderRestoresTheGrid() {
        assertNull(PluginSurface().selectedWeek(plan, modules))
        assertNull(surface(paused = true).selectedWeek(plan, modules))
        assertNull(surface(plugin.copy(enabled = false)).selectedWeek(plan, modules))
        assertNull(surface(plugin.copy(blocked = true)).selectedWeek(plan, modules))
        assertNull(surface(plugin.copy(grants = emptySet())).selectedWeek(plan, modules))
        val previous = modules
        modules = modules.changed(Builtin.ScheduleView, false)
        assertNull(surface().selectedWeek(plan, modules))
        assertNull(surface().selectedWeek(plan, previous))
        modules = modules.changed(Builtin.ScheduleView, true)
        assertNull(surface().selectedWeek(plan, previous))
        assertNotNull(surface().selectedWeek(plan, modules))
        modules = modules.changed(Builtin.ScheduleData, false).changed(Builtin.ScheduleData, true)
        assertNull(surface().selectedWeek(plan, previous))
    }

    @Test fun sameIdCannotTransferTheViewToAnotherPublisher() {
        val signer = "catalog:" + "1".repeat(64)
        val signed = plugin.copy(settingsIssuer = signer)
        val selected = plan.copy(scheduleView = PagePreference(page.id, signed.settingsOrigin))
        val next = signed.copy(pkg = pkg.copy(sha256 = "a".repeat(64), version = "0.2.0"))
        assertNotNull(surface(next).selectedWeek(selected, modules))
        assertNull(surface(next).selectedWeek(plan, modules))
        assertNull(surface(next.copy(settingsIssuer = "catalog:" + "2".repeat(64))).selectedWeek(selected, modules))
        assertNull(surface(next.copy(pkg = next.pkg.copy(source = "other"))).selectedWeek(selected, modules))
        assertNull(surface(plugin.copy(pkg = next.pkg)).selectedWeek(plan, modules))
    }

    @Test fun accountSyncAndActionsAreNeverAttachedToAnOfflineWeekTab() {
        val original = pkg.cards.single()
        for (node in listOf(PluginNode.NextAssignment, PluginNode.NextExam, PluginNode.NextCourse, PluginNode.Button("考试"))) {
            val card = original.copy(root = PluginNode.Group(listOf(PluginNode.ScheduleWeek, node)))
            val mixed = plugin.copy(pkg = pkg.copy(cards = listOf(card)))
            assertNull(surface(mixed).selectedWeek(plan, modules))
        }
    }

    @Test fun pageChoicesControlAvailabilityAndRemainSeparateFromOverview() {
        val settings = PluginSettings(1, listOf(SettingField("show", SettingKind.Toggle, "显示", "off")))
        val condition = PluginNode.IfSetting("show", "on", listOf(PluginNode.ScheduleWeek))
        val card = pkg.cards.single().copy(root = condition, settings = settings)
        val host = surface(plugin.copy(pkg = pkg.copy(cards = listOf(card))))
        assertNull(host.selectedWeek(plan, modules))
        val key = PageCardKey(page.id, card.id)
        val saved = SavedCardPreferences(plugin.settingsOrigin, settings.save(mapOf("show" to "on")))
        assertNotNull(host.selectedWeek(plan.copy(pageSettings = mapOf(key to saved)), modules))
        assertFalse(host.cards.getValue(card.id).showsWeek)
        val stale = saved.copy(choices = saved.choices.copy(version = 2))
        assertNull(host.selectedWeek(plan.copy(pageSettings = mapOf(key to stale)), modules))
    }
}
