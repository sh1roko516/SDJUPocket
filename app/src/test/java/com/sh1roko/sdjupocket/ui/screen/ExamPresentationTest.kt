package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.contracts.academic.Exam
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewOption
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.extensions.InstalledPlugin
import com.sh1roko.sdjupocket.extensions.PluginCapability
import com.sh1roko.sdjupocket.extensions.PluginCard
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginNode
import com.sh1roko.sdjupocket.extensions.PluginPackage
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.workspace.CardWidth
import com.sh1roko.sdjupocket.workspace.WorkspaceCard
import com.sh1roko.sdjupocket.workspace.WorkspaceCodec
import com.sh1roko.sdjupocket.workspace.WorkspaceState
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ExamPresentationTest {
    private val pkg = System.getProperty("officialExamPackage")?.let { path ->
        PluginCodec.parse(java.io.File(path).inputStream().use(PluginCodec::read))
    } ?: PluginPackage(
        "demo.community", "社区考试", "1.0.0", "demo.publisher", setOf(PluginCodec.EXAM_SUMMARY_READ),
        listOf(PluginCard("demo.community/summary", "考试安排", PluginNode.ExamSummary())), "a".repeat(64), 7, 7,
    )
    private val plugin = InstalledPlugin(pkg, true, pkg.permissions, false)
    private var modules = ModuleSnapshot()
    private var current = true
    private fun surface(item: InstalledPlugin = plugin, paused: Boolean = false) =
        PluginSurface(PluginState(listOf(item), paused), { modules }) { current }

    private val host = surface()
    private val binding = host.cards.values.single()
    private val options = OverviewOptions().set(OverviewOption.ExamSeat, true).set(OverviewOption.MoreExams, true)
    private val native = WorkspaceCard.create(OverviewItem.Exams).copy(width = CardWidth.Right, options = options)
    private val selected = native.copy(presentation = binding.presentation)
    private val base = WorkspaceState.migrate().active
    private fun state(vararg cards: WorkspaceCard) =
        WorkspaceState(base.id, listOf(base.copy(cards = cards.toList())))

    @Test fun publishedLayoutMatchesTheNativeFieldsAcrossAllVisibilityCombinations() {
        val layout = requireNotNull(binding.examSummary)
        assertEquals(PluginNode.ExamSummary(), layout)
        assertEquals(setOf(PluginCodec.EXAM_SUMMARY_READ), pkg.permissions)
        for (alias in listOf("座位", "座次", " 座位号 ", "座号", "座位号码")) {
            val exam = Exam("考试", "期末", "", "A101", mapOf(alias to "08", "其它" to "不可见"))
            for (flags in 0..15) {
                val choice = OverviewOptions()
                    .set(OverviewOption.ExamPlace, flags and 1 != 0)
                    .set(OverviewOption.ExamSeat, flags and 2 != 0)
                    .set(OverviewOption.ExamType, flags and 4 != 0)
                    .set(OverviewOption.MoreExams, flags and 8 != 0)
                for (compact in listOf(false, true)) {
                    val separator = if (compact) "\n" else " · "
                    val place = listOfNotNull("A101".takeIf { flags and 1 != 0 }, "座位号 08".takeIf { flags and 2 != 0 })
                    val type = listOfNotNull("期末".takeIf { flags and 4 != 0 }, "共 6 场待参加")
                    val expected = listOf(place, type).filter { it.isNotEmpty() }.map { it.joinToString(separator) }
                    assertEquals(expected, exam.detailLines(choice, 6, compact, layout))
                }
            }
        }
        val unknown = Exam("考试", "", "", "", mapOf("座位号" to " "))
        assertEquals(listOf("地点待公布"), unknown.detailLines(options, null, false, layout))
        val other = PluginNode.ExamSummary(listOf(listOf("count", "type"), listOf("seat"), listOf("place")))
        assertEquals(listOf("共 2 场待参加", "地点待公布"), unknown.detailLines(options, 2, false, other))
    }

    @Test fun switchingInPlacePreservesPositionAndIndependentSettingsAndSkipsExtraReads() {
        val clock = WorkspaceCard.create(OverviewItem.Clock)
        val before = state(clock, native)
        val slot = before.active.pluginSlot(binding)
        assertEquals(Placement.Present, slot.action)
        val after = PlacementPrompt(before, binding, slot).applyTo(before, host)
        assertEquals(listOf(clock, selected), after.active.cards)
        assertTrue(after.active.usesPlugins())
        assertSame(binding, host.selectedPresentation(selected, modules))
        assertTrue(host.readsExams(binding, modules))
        assertFalse(host.reads(binding, modules, PluginCapability.Exams))
        assertTrue(host.opensExams(binding, modules))
        assertEquals(Placement.Visible, after.active.pluginSlot(binding).action)
        assertEquals(Placement.Restore, state(selected.copy(visible = false)).active.pluginSlot(binding).action)
        assertFalse(state(selected.copy(visible = false)).active.usesPlugins())
        assertEquals(Placement.Add, state(clock).active.pluginSlot(binding).action)
        assertEquals(selected.presentation, binding.newOverviewCard().presentation)
        assertTrue(host.overviewRows(after.active.cards).isEmpty())
        assertEquals(listOf(OverviewItem.Exams), host.refreshSources(listOf(OverviewItem.Exams), listOf(binding), modules))
    }

    @Test fun legacyExtensionSlotRequiresExplicitConversionAndKeepsItsIdentity() {
        val legacy = WorkspaceCard(native.instance, binding.card.id, width = CardWidth.Half, visible = false)
        val old = state(legacy, WorkspaceCard.create(OverviewItem.Exams))
        val slot = old.active.pluginSlot(binding)
        assertEquals(Placement.Convert, slot.action)
        assertFalse(binding.convertLegacy(legacy).visible)
        val next = PlacementPrompt(old, binding, slot).applyTo(old, host).active
        assertEquals(2, next.cards.size)
        assertEquals(legacy.instance, next.cards.first().instance)
        assertEquals(CardWidth.Half, next.cards.first().width)
        assertTrue(next.cards.first().visible)
        assertSame(binding, host.selectedPresentation(next.cards.first(), modules))
        assertSame(old.active.cards.last(), next.cards.last())
        assertEquals(Placement.Visible, next.pluginSlot(binding).action)
        assertEquals(Placement.Unsupported, state(legacy.copy(configVersion = 2)).active.pluginSlot(binding).action)
    }

    @Test fun fallbackKeepsTheNativeSlotButNeverRunsAnOldOrUnauthorizedPresentation() {
        for (other in listOf(
            PluginSurface(), surface(paused = true), surface(plugin.copy(enabled = false)),
            surface(plugin.copy(grants = setOf(PluginCodec.EXAMS_READ))), surface(plugin.copy(blocked = true)),
            surface(plugin.copy(settingsIssuer = "catalog:" + "c".repeat(64))),
        )) {
            assertNull(other.selectedPresentation(selected, modules))
            assertTrue(selected.available(modules, other.cards.keys))
        }
        assertNull(host.selectedPresentation(native, modules))
        assertNull(host.selectedPresentation(WorkspaceCard.create(OverviewItem.Clock).copy(presentation = binding.presentation), modules))
        val old = modules
        val before = state(native)
        val prompt = PlacementPrompt(before, binding, before.active.pluginSlot(binding))
        modules = old.changed(Builtin.Academic, false)
        assertFalse(host.canPlace(binding))
        assertThrows(IllegalArgumentException::class.java) { prompt.applyTo(before, host) }
        assertNull(host.selectedPresentation(selected, modules))
        modules = modules.changed(Builtin.Academic, true)
        assertNull(host.selectedPresentation(selected, old))
        assertSame(binding, host.selectedPresentation(selected, modules))
        current = false
        assertNull(host.selectedPresentation(selected, modules))
    }

    @Test fun privateLayoutRoundTripsButPublicTemplatesPreserveOnlyNativeAppearance() {
        val state = state(selected)
        val raw = WorkspaceCodec.encode(state)
        assertEquals(6, JSONObject(raw).getInt("schema"))
        assertEquals(state, WorkspaceCodec.decodeBackup(raw))
        val wrong = JSONObject(raw).put("schema", 5).toString()
        assertThrows(IllegalArgumentException::class.java) { WorkspaceCodec.decodeBackup(wrong) }
        val template = WorkspaceCodec.exportTemplate(state.active)
        assertFalse(template.contains(pkg.sha256) || template.contains(pkg.id))
        val clean = WorkspaceCodec.importTemplate(template).cards.single()
        assertEquals(native.copy(instance = clean.instance), clean)
        val forged = JSONObject(template)
        val view = JSONObject(raw).getJSONArray("workspaces").getJSONObject(0).getJSONArray("cards")
            .getJSONObject(0).getJSONObject("presentation")
        forged.getJSONArray("cards").getJSONObject(0).put("presentation", view)
        assertThrows(IllegalArgumentException::class.java) { WorkspaceCodec.importTemplate(forged.toString()) }
    }
}
