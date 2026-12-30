package com.sh1roko.sdjupocket.workspace

import com.sh1roko.sdjupocket.data.local.OverviewLayout
import com.sh1roko.sdjupocket.extensions.CardPreferences
import com.sh1roko.sdjupocket.extensions.SavedCardPreferences
import com.sh1roko.sdjupocket.extensions.SettingKind
import com.sh1roko.sdjupocket.extensions.SettingValue
import com.sh1roko.sdjupocket.extensions.SettingsOrigin
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WorkspacePluginSettingsTest {
    private val initial = WorkspaceState.migrate()
    private val key = PageCardKey("community.note/page.today", "community.note/post_it")
    private fun choices(text: String) = SavedCardPreferences(
        SettingsOrigin("demo", "a".repeat(64)), CardPreferences(2, mapOf(
            "first" to SettingValue(SettingKind.Choice, "exam"),
            "lesson" to SettingValue(SettingKind.Toggle, "off"),
            "note" to SettingValue(SettingKind.Text, text),
        )),
    )
    private val overview = initial.active.copy(cards = initial.active.cards.take(2).mapIndexed { index, card ->
        WorkspaceCard(card.instance, key.card, preferences = choices("private-$index 📚 / \\ \""))
    })
    private val state = WorkspaceState(overview.id, listOf(overview)).configurePage(key, choices("private-page"))
    private val week = PagePreference(
        "community.week/page.this-week", SettingsOrigin("community.examples", "b".repeat(64), "catalog:" + "c".repeat(64)),
    )

    @Test fun publicWidthsNeverEnablePrivatePluginSettingsOrNavigation() {
        val slot = NavShortcut.newId()
        val plan = state.active.copy(
            tabs = listOf(Workspace.HOME, slot, Workspace.MORE),
            navigation = mapOf(slot to NavShortcut("常用", listOf(NavShortcut.PAYMENT))),
            cards = state.active.cards.map { it.copy(width = CardWidth.Half) },
            scheduleView = week,
        )
        val sized = state.copy(workspaces = listOf(plan))
        val privateText = WorkspaceCodec.encode(sized)
        assertEquals(sized, WorkspaceCodec.decodeBackup(privateText))
        val raw = WorkspaceCodec.exportTemplate(plan)
        for (secret in listOf("private-", "issuer", "digest", "navigation", slot, "scheduleView", "pageSettings")) {
            assertFalse(raw.contains(secret))
        }
        val copy = WorkspaceCodec.importTemplate(raw)
        assertEquals(listOf(Workspace.HOME, Workspace.MORE), copy.tabs)
        assertTrue(copy.cards.all { it.width == CardWidth.Half })
        assertFalse(copy.hasPluginSettings)
        val original = JSONObject(privateText).getJSONArray("workspaces").getJSONObject(0)
        for (key in listOf("navigation", "pageSettings", "scheduleView")) {
            assertThrows(IllegalArgumentException::class.java) {
                WorkspaceCodec.importTemplate(JSONObject(raw).put(key, original.get(key)).toString())
            }
        }
        val injected = JSONObject(raw)
        injected.getJSONArray("cards").getJSONObject(0).put(
            "config", original.getJSONArray("cards").getJSONObject(0).getJSONObject("config"),
        )
        assertThrows(IllegalArgumentException::class.java) { WorkspaceCodec.importTemplate(injected.toString()) }
    }

    @Test fun scheduleChoiceIsPrivateToThePlanAndClearingItRestoresThePreviousFormat() {
        assertFalse(initial.active.copy(scheduleView = week).usesPlugins())
        for ((original, schema) in listOf(initial to 1, state to 2)) {
            val legacy = WorkspaceCodec.encode(original)
            assertEquals(schema, JSONObject(legacy).getInt("schema"))
            assertFalse(legacy.contains("scheduleView"))
            val selected = original.active.copy(scheduleView = week)
            val copy = selected.duplicate("复制")
            assertEquals(week, copy.scheduleView)
            val next = original.copy(workspaces = original.workspaces + copy)
            val raw = WorkspaceCodec.encode(next)
            assertEquals(3, JSONObject(raw).getInt("schema"))
            assertEquals(next, WorkspaceCodec.decode(raw))
            assertEquals(next, WorkspaceCodec.decodeBackup(raw))
            assertNull(next.active.scheduleView)
            val cleared = original.copy(workspaces = listOf(selected.copy(scheduleView = null)))
            assertEquals(legacy, WorkspaceCodec.encode(cleared))
            val exported = WorkspaceCodec.exportTemplate(selected)
            assertFalse(exported.contains("scheduleView"))
            assertFalse(exported.contains("community.week"))
            assertFalse(exported.contains(week.origin.digest))
            assertFalse(exported.contains(week.origin.issuer))
            assertNull(WorkspaceCodec.importTemplate(exported).scheduleView)
            val view = JSONObject(raw).getJSONArray("workspaces").getJSONObject(1).getJSONObject("scheduleView")
            assertThrows(IllegalArgumentException::class.java) {
                WorkspaceCodec.importTemplate(JSONObject(exported).put("scheduleView", view).toString())
            }
        }
    }

    @Test fun forgedScheduleViewCannotBypassPageOriginOrSchemaChecks() {
        val next = state.copy(workspaces = listOf(state.active.copy(scheduleView = week)))
        val raw = WorkspaceCodec.encode(next)
        fun reject(edit: (JSONObject, JSONObject) -> Unit) {
            val root = JSONObject(raw)
            edit(root, root.getJSONArray("workspaces").getJSONObject(0))
            assertThrows(IllegalArgumentException::class.java) { WorkspaceCodec.decode(root.toString()) }
            assertThrows(IllegalArgumentException::class.java) { WorkspaceCodec.decodeBackup(root.toString()) }
        }
        for (wrong in listOf(1, 2, 4, "3")) reject { root, _ -> root.put("schema", wrong) }
        reject { _, plan -> plan.remove("scheduleView") }
        reject { _, plan -> plan.put("scheduleView", JSONObject.NULL) }
        for (bad in listOf(
            "host.schedule/page.week", "official.view/page.week", "week/page.current", "community.week/view",
            "community.week/page.today_now", "community.week/page." + "a".repeat(49), "a." + "b".repeat(90) + "/page.week",
        )) reject { _, plan -> plan.getJSONObject("scheduleView").put("page", bad) }
        for ((field, value) in listOf(
            "page" to 42, "source" to "bad/source", "digest" to "bad", "issuer" to "unknown",
            "grants" to "schedule.week.read", "enabled" to true,
        )) reject { _, plan -> plan.getJSONObject("scheduleView").put(field, value) }
        reject { _, plan -> plan.getJSONObject("scheduleView").remove("issuer") }
    }

    @Test fun independentInstancesAndPageSlotsPersistWithoutNeedingInstalledCode() {
        val other = key.copy(page = "community.note/page.tomorrow")
        val next = state.configurePage(other, choices("other"))
        assertEquals(3, next.active.revision)
        assertEquals(choices("private-page"), next.active.pageSettings[key])
        assertEquals(choices("other"), next.active.pageSettings[other])
        assertSame(next, next.configurePage(other, choices("other")))
        assertNotEquals(next.active.cards.first().preferences, next.active.cards.last().preferences)
        assertEquals(state.active.pageSettings, next.configurePage(other, null).active.pageSettings)
        val raw = WorkspaceCodec.encode(next)
        assertEquals(2, JSONObject(raw).getInt("schema"))
        assertEquals(next, WorkspaceCodec.decode(raw))
        assertEquals(next, WorkspaceCodec.decodeBackup(raw))
        assertEquals(next, state.merge(next).merge(state))
        assertFalse(next.toString().contains("private-"))
        val clone = next.active.duplicate("复制")
        assertEquals(next.active.pageSettings, clone.pageSettings)
        assertNotEquals(next.active.cards.first().instance, clone.cards.first().instance)
        val switched = WorkspaceState(clone.id, listOf(next.active, clone)).configurePage(key, null)
        assertNull(switched.active.pageSettings[key])
        assertEquals(next.active, switched.workspaces.first())
    }

    @Test fun settingsCannotCrossAccountsOrOverwriteAConcurrentWorkspaceEdit() {
        val disk = mutableMapOf<String, String>()
        fun open() = WorkspaceStore({ OverviewLayout() }, disk::get) { id, content -> disk[id] = content }
        val session = open()
        assertTrue(session.replace("A", initial, state))
        assertFalse(session.replace("A", initial, initial.configurePage(key, choices("stale"))))
        assertEquals(initial, open().snapshot("B"))
        assertEquals(state, open().snapshot("A"))
        val keyA = WorkspaceStore.storageKey("A")
        disk[keyA] = disk.getValue(keyA).replace("private-page", "<bad>")
        assertEquals(initial, open().snapshot("A"))
        assertTrue(disk.getValue(keyA).contains("<bad>"))
    }

    @Test fun largeCopiesAreBoundedByCombinedUtf8BytesAndCanStillBeExportedAsTemplates() {
        val field = choices("字".repeat(80))
        val long = field.copy(choices = CardPreferences(1, (1..8).associate {
            "note_$it" to field.choices.values.getValue("note")
        }))
        val pageSettings = (1..160).associate { key.copy(page = "community.note/page.test-$it") to long }
        val bulk = overview.copy(pageSettings = pageSettings)
        val single = WorkspaceState(bulk.id, listOf(bulk))
        assertEquals(single, WorkspaceCodec.decodeBackup(WorkspaceCodec.encode(single)))
        val pair = single.copy(workspaces = single.workspaces + bulk.duplicate("第二份"))
        assertEquals(pair, WorkspaceCodec.decodeBackup(WorkspaceCodec.encode(pair)))
        val multiple = pair.copy(workspaces = pair.workspaces + bulk.duplicate("第三份"))
        assertThrows(IllegalArgumentException::class.java) { WorkspaceCodec.encode(multiple) }
        assertFalse(WorkspaceCodec.importTemplate(WorkspaceCodec.exportTemplate(bulk)).hasPluginSettings)
    }

    @Test fun publicTemplatesStayAtV1AndRejectPrivatePayloads() {
        val exported = WorkspaceCodec.exportTemplate(state.active)
        assertFalse(exported.contains("private-"))
        assertFalse(exported.contains("lesson"))
        assertFalse(exported.contains("issuer"))
        assertFalse(exported.contains("a".repeat(64)))
        assertFalse(exported.contains("pageSettings"))
        val template = JSONObject(exported)
        assertEquals(1, template.getInt("schema"))
        val copy = WorkspaceCodec.importTemplate(exported)
        assertFalse(copy.hasPluginSettings)
        assertEquals(overview.cards.map { it.type }, copy.cards.map { it.type })
        assertEquals(1, JSONObject(WorkspaceCodec.encode(WorkspaceState(copy.id, listOf(copy)))).getInt("schema"))
        val raw = JSONObject(WorkspaceCodec.encode(state))
        val plan = raw.getJSONArray("workspaces").getJSONObject(0)
        template.put("pageSettings", plan.getJSONArray("pageSettings"))
        assertThrows(IllegalArgumentException::class.java) { WorkspaceCodec.importTemplate(template.toString()) }
        template.remove("pageSettings")
        template.getJSONArray("cards").getJSONObject(0).put("config", plan.getJSONArray("cards").getJSONObject(0).get("config"))
        assertThrows(IllegalArgumentException::class.java) { WorkspaceCodec.importTemplate(template.toString()) }
        raw.put("schema", 1)
        assertThrows(IllegalArgumentException::class.java) { WorkspaceCodec.decodeBackup(raw.toString()) }
    }

    @Test fun repeatedFieldsMalformedValuesAndCrossOwnerPageSlotsNeverActivate() {
        fun reject(edit: (JSONObject, JSONObject) -> Unit) {
            val root = JSONObject(WorkspaceCodec.encode(state))
            val workspace = root.getJSONArray("workspaces").getJSONObject(0)
            val card = workspace.getJSONArray("cards").getJSONObject(0)
            edit(workspace, card)
            assertThrows(IllegalArgumentException::class.java) { WorkspaceCodec.decodeBackup(root.toString()) }
            assertThrows(IllegalArgumentException::class.java) { WorkspaceCodec.decode(root.toString()) }
        }
        reject { _, card -> card.put("configVersion", 9) }
        reject { _, card -> card.getJSONObject("config").put("issuer", "unverified") }
        reject { _, card -> card.getJSONObject("config").put("source", "x/a") }
        reject { _, card -> card.put("type", "host.private/custom") }
        reject { _, card -> card.getJSONObject("config").put("version", "2") }
        reject { _, card -> card.getJSONObject("config").put("version", 0) }
        reject { _, card ->
            val values = card.getJSONObject("config").getJSONArray("values")
            values.put(values.get(0))
        }
        reject { _, card -> card.getJSONObject("config").put("script", "anything") }
        for (bad in listOf("x", "off/on", "true", 1, true, JSONObject.NULL)) reject { _, card ->
            card.getJSONObject("config").getJSONArray("values").getJSONObject(1).put("value", bad)
        }
        reject { workspace, _ ->
            workspace.getJSONArray("pageSettings").getJSONObject(0)
                .getJSONObject("settings").put("digest", "wrong")
        }
        reject { workspace, _ ->
            workspace.getJSONArray("pageSettings").getJSONObject(0)
                .getJSONObject("settings").getJSONArray("values").getJSONObject(2).put("value", "x".repeat(81))
        }
        for (bad in listOf("community.other/page.today", "community.note/other", "community.note/page._x")) {
            reject { workspace, _ -> workspace.getJSONArray("pageSettings").getJSONObject(0).put("page", bad) }
        }
        reject { workspace, _ -> workspace.getJSONArray("pageSettings").apply { put(get(0)) } }
        val builtin = initial.active.cards.first().copy(preferences = choices("no"))
        assertThrows(IllegalArgumentException::class.java) { builtin.validate() }
    }
}
