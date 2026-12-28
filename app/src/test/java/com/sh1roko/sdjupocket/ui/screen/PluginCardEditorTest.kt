package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.extensions.*
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.workspace.*
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class PluginCardEditorTest {
    private val schema = PluginSettings(1, listOf(
        SettingField("exam", SettingKind.Toggle, "考试", "on"),
        SettingField("note", SettingKind.Text, "备注", "默认"),
    ))
    private val card = PluginCard("demo.focus/main", "最近", PluginNode.Group(listOf(
        PluginNode.IfSetting("exam", "on", listOf(PluginNode.NextExam, PluginNode.Button("考试"))),
        PluginNode.SettingText("note"),
    )), schema)
    private val first = WorkspaceCard(UUID.randomUUID().toString(), card.id)
    private val second = first.copy(instance = UUID.randomUUID().toString())
    private val plan = Workspace(UUID.randomUUID().toString(), "日常", cards = listOf(first, second))
    private val state = WorkspaceState(plan.id, listOf(plan))
    private val grants = setOf(PluginCodec.EXAMS_READ)
    private val install = InstalledPlugin(
        PluginPackage(
            "demo.focus", "示例", "1.0.0", "demo", grants, listOf(card), "a".repeat(64), 4, 4,
            listOf("today", "tomorrow").map { PluginPageSpec("demo.focus/page.$it", it, listOf(card.id)) },
        ),
        true, grants, false,
    )
    private val modules = ModuleSnapshot()
    private var active = true
    private fun catalog(item: InstalledPlugin = install) = PluginSurface(PluginState(listOf(item)), { modules }) { active }
    private val surface = catalog()
    private val binding = surface.cards.getValue(card.id)
    private val request = binding.editorKey("owner", plan, first.instance)
    private val custom = SavedCardPreferences(install.settingsOrigin, schema.save(mapOf("note" to "自定义", "exam" to "off")))

    @Test fun separateOverviewCopiesAndPagesDriveActualReadsAndActions() {
        val target = checkNotNull(surface.editorTarget("owner", plan, null, request))
        val changed = target.applyTo(state, custom)
        val overview = surface.overviewRows(changed.active.cards)
        assertEquals(2L, changed.active.revision)
        assertEquals(custom, changed.active.cards.first().preferences)
        assertNull(changed.active.cards.last().preferences)
        assertFalse(surface.readsExams(overview.getValue(first.instance), modules))
        assertTrue(surface.readsExams(overview.getValue(second.instance), modules))
        val (a, b) = surface.pages.values.toList()
        val key = binding.editorKey("owner", changed.active, card.id, a.spec.id)
        assertNull(surface.editorTarget("owner", changed.active, b, key))
        val page = checkNotNull(surface.editorTarget("owner", changed.active, a, key))
        val next = page.applyTo(changed, custom)
        assertFalse(surface.opensExams(a.rows(next.active).getValue(card.id), modules))
        assertTrue(surface.opensExams(b.rows(next.active).getValue(card.id), modules))
        assertEquals(changed.active.cards, next.active.cards)
        assertEquals(3L, next.active.revision)
        val reset = checkNotNull(surface.editorTarget("owner", next.active, a, key.copy(revision = 3)))
        val restored = reset.applyTo(next, null)
        assertTrue(restored.active.pageSettings.isEmpty())
        assertEquals(custom, restored.active.cards.first().preferences)
        assertEquals(state, WorkspaceCodec.decodeBackup(WorkspaceCodec.encode(state)))
        assertEquals(next, WorkspaceCodec.decodeBackup(WorkspaceCodec.encode(next)))
    }

    @Test fun identityChecksAlsoCoverSavedInputAndSameArchiveFromDifferentDistributor() {
        val fields = listOf("on", "未提交备注")
        val raw = request.address() + fields
        assertEquals(request, PluginEditorKey.restore(request.address()))
        assertEquals(fields, request.restoreInputs(raw, 2))
        assertNull(request.restoreInputs(raw, 3))
        val fromCatalog = install.copy(settingsIssuer = "catalog:" + "1".repeat(64))
        val replacement = catalog(fromCatalog)
        assertNull(replacement.editorTarget("owner", plan, null, request))
        val reviewed = replacement.cards.getValue(card.id).configured(custom)
        assertTrue(reviewed.display.review)
        assertNull(reviewed.display.root)
        val otherKeys = listOf(
            request.copy(owner = "other"), request.copy(plan = UUID.randomUUID().toString()),
            request.copy(revision = 2), request.copy(row = second.instance),
            request.copy(page = "demo.focus/page.today"), request.copy(origin = fromCatalog.settingsOrigin),
            request.copy(origin = install.settingsOrigin.copy(digest = "b".repeat(64))),
        )
        otherKeys.forEach { assertNull(it.restoreInputs(raw, 2)) }
        assertNull(surface.editorTarget("other", plan, null, request))
        assertNull(surface.editorTarget("owner", plan.copy(revision = 2), null, request))
        assertNull(surface.editorTarget("owner", plan.copy(cards = listOf(first.copy(visible = false))), null, request))
        assertNull(catalog(install.copy(grants = emptySet())).editorTarget("owner", plan, null, request))
        active = false
        assertNull(surface.editorTarget("owner", plan, null, request))
    }

    @Test fun replacementAndUncommittedValuesCannotRebindToAnotherSlot() {
        val target = checkNotNull(surface.editorTarget("owner", plan, null, request))
        val changed = target.applyTo(state, custom)
        assertThrows(IllegalArgumentException::class.java) { target.applyTo(changed, null) }
        assertThrows(IllegalArgumentException::class.java) {
            target.applyTo(state, custom.copy(origin = custom.origin.copy(issuer = "catalog:" + "2".repeat(64))))
        }
        assertSame(state, target.applyTo(state, null))
        val hidden = changed.active.cards.map { it.copy(preferences = custom) }
        assertFalse(surface.overviewRows(hidden).values.any { surface.readsExams(it, modules) })
        assertTrue(surface.overviewRows(hidden.map { it.copy(visible = false) }).isEmpty())
    }
}
