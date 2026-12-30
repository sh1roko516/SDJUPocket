package com.sh1roko.sdjupocket.workspace

import com.sh1roko.sdjupocket.data.local.OverviewLayout
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WorkspaceNavigationTest {
    private val modules = ModuleSnapshot()
    private val original = WorkspaceState.migrate()
    private val notice = "official.notice/open"
    private val page = "community.week/page.current"
    private val pay = NavShortcut.PAYMENT
    private val first = NavShortcut.newId()
    private val second = NavShortcut.newId()
    private val folder = NavShortcut("校园生活", listOf(pay, page, notice))
    private val shortcut = NavShortcut(targets = listOf(notice))
    private val tabs = listOf(Workspace.HOME, first, second, Workspace.MORE)
    private val plan = original.active.copy(
        revision = 2, tabs = tabs, navigation = mapOf(first to folder, second to shortcut),
    )
    private val state = original.copy(workspaces = listOf(plan))

    @Test fun privateRoundTripPreservesOrderAndFreshCopiesHaveIndependentSlotIds() {
        val copy = plan.duplicate("另一份")
        val both = WorkspaceState(copy.id, listOf(plan, copy))
        val raw = WorkspaceCodec.encode(both)
        assertEquals(4, JSONObject(raw).getInt("schema"))
        assertEquals(both, WorkspaceCodec.decode(raw))
        assertEquals(both, WorkspaceCodec.decodeBackup(raw))
        assertTrue(copy.navigation.keys.none { it in plan.navigation })
        assertEquals(listOf(folder, shortcut), copy.tabs.mapNotNull(copy.navigation::get))
        assertEquals(both, original.merge(both).merge(both))
        val collision = copy.copy(tabs = plan.tabs, navigation = plan.navigation)
        reject { WorkspaceState(copy.id, listOf(plan, collision)).validate() }
    }

    @Test fun missingActionsStayInPlaceButNeverBecomePageIdsOrLaunchTargets() {
        assertEquals(listOf(Workspace.HOME, Workspace.MORE), plan.availableTabs(modules))
        assertTrue(plan.usesPlugins())
        assertEquals(listOf(page), plan.missing(modules))
        val disabled = ModuleSnapshot(setOf(Builtin.Payment.id, Builtin.Notice.id))
        assertEquals(setOf(pay, notice), plan.missing(disabled, pages = setOf(page)).toSet())
        assertTrue(plan.missing(modules, pages = setOf(page)).isEmpty())
        val unknown = "example.future/open"
        val builtIns = plan.copy(navigation = plan.navigation + (first to NavShortcut("常用", listOf(pay, unknown))))
        builtIns.validate()
        assertEquals(listOf(unknown), builtIns.missing(modules))
        assertFalse(builtIns.usesPlugins())
        val invalid = plan.copy(start = first)
        assertEquals(Workspace.HOME, invalid.safeStart(modules))
        reject { invalid.validate() }
    }

    @Test fun publicTemplatesExcludeSlotsAndRejectInjectedNavigation() {
        val raw = WorkspaceCodec.exportTemplate(plan)
        for (privateText in listOf(first, second, notice, pay, page, "校园生活", "navigation")) {
            assertFalse(raw.contains(privateText))
        }
        assertEquals(listOf(Workspace.HOME, Workspace.MORE), WorkspaceCodec.importTemplate(raw).tabs)
        val root = JSONObject(raw)
        reject { WorkspaceCodec.importTemplate(root.put("navigation", JSONArray()).toString()) }
        root.remove("navigation")
        reject { WorkspaceCodec.importTemplate(root.put("tabs", JSONArray(tabs)).toString()) }
    }

    @Test fun invalidTargetsFoldersAndDuplicateDirectButtonsCannotBeSaved() {
        for (label in listOf("", " ", " 学习", "校园 ", "文字\n", "切\u202e换", "\u200b", "\u2060\u0301", "课".repeat(9))) {
            reject { folder.copy(folder = label).validate() }
        }
        for (target in listOf(first, "https://example.invalid", "Payment", "host.home", "host.core/appearance",
            requireNotNull(modules.tabId("Schedule")), "community.week/page.not.valid")) {
            reject { NavShortcut(targets = listOf(target)).validate() }
        }
        reject { folder.copy(targets = emptyList()).validate() }
        reject { folder.copy(targets = listOf(pay, pay)).validate() }
        reject { folder.copy(targets = List(9) { "example.future/run$it" }).validate() }
        reject { folder.copy(folder = null).validate() }
        reject { plan.copy(navigation = plan.navigation + (first to shortcut)).validate() }
        reject { plan.copy(tabs = tabs - first).validate() }
        reject { plan.copy(navigation = plan.navigation - first).validate() }
        plan.copy(tabs = tabs + pay).validate()
        reject {
            plan.copy(tabs = tabs + pay, navigation = plan.navigation + (first to NavShortcut(targets = listOf(pay)))).validate()
        }
    }

    @Test fun structuralDamageRejectsEntireBackupAndRestoresPreviousLocalSnapshot() {
        val raw = WorkspaceCodec.encode(state)
        val root = JSONObject(raw)
        reject { WorkspaceCodec.decodeBackup(root.put("schema", 3).toString()) }
        root.put("schema", 4)
        val entries = root.getJSONArray("workspaces").getJSONObject(0).getJSONArray("navigation")
        entries.put(entries.getJSONObject(0))
        val broken = root.toString()
        reject { WorkspaceCodec.decodeBackup(broken) }
        val key = WorkspaceStore.storageKey("A")
        val disk = mapOf(
            key to broken, "$key.previous" to raw,
            WorkspaceStore.storageKey("B") to WorkspaceCodec.encode(original),
        )
        val store = WorkspaceStore({ OverviewLayout() }, disk::get) { _, _ -> fail("Do not overwrite damaged files") }
        assertEquals(state, store.snapshot("A"))
        assertEquals(original, store.snapshot("B"))
    }

    private fun reject(block: () -> Unit) {
        assertThrows(IllegalArgumentException::class.java) { block() }
    }
}
