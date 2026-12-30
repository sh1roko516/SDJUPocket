package com.sh1roko.sdjupocket.workspace

import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewLayout
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WorkspaceCodecTest {
    private val state = WorkspaceState.migrate(OverviewLayout.decode("clock,schedule|seconds,teacher"))
    private val plan = state.active.copy(
        revision = 42,
        name = "考试周",
        actions = listOf("official.notice/open"),
    )

    private fun template() = JSONObject(WorkspaceCodec.exportTemplate(plan))
    private fun JSONObject.card(index: Int = 0) = getJSONArray("cards").getJSONObject(index)
    private fun reject(block: () -> Unit) {
        assertThrows(IllegalArgumentException::class.java) { block() }
    }

    @Test fun widthsFollowIndividualInstancesIncludingHiddenCardsAndInactivePlans() {
        val cards = CardWidth.entries.map { width ->
            WorkspaceCard.create(OverviewItem.Schedule, 1).copy(visible = width != CardWidth.Right, width = width)
        }
        val sized = plan.duplicate("下周").copy(cards = cards)
        val personal = WorkspaceState(plan.id, listOf(plan, sized))
        val raw = WorkspaceCodec.encode(personal)
        assertEquals(5, JSONObject(raw).getInt("schema"))
        assertEquals(personal, WorkspaceCodec.decode(raw))
        assertEquals(personal, WorkspaceCodec.decodeBackup(raw))

        val template = JSONObject(WorkspaceCodec.exportTemplate(sized))
        assertEquals(2, template.getInt("schema"))
        assertFalse(template.card().has("width"))
        assertEquals(listOf("full", "half", "left", "right"), (1..4).map { template.card(it).getString("width") })
        val restored = WorkspaceCodec.importTemplate(template.toString())
        assertEquals(cards, restored.cards.mapIndexed { i, card -> card.copy(instance = cards[i].instance) })
        WorkspaceState(restored.id, personal.workspaces + restored + sized.duplicate("副本")).validate()

        val reset = sized.copy(revision = 2, cards = cards.map { it.copy(width = CardWidth.Auto) })
        val next = personal.copy(workspaces = listOf(plan, reset))
        assertEquals(next, personal.merge(next).merge(personal))
        val legacy = WorkspaceCodec.encode(next)
        assertEquals(1, JSONObject(legacy).getInt("schema"))
        assertFalse(legacy.contains("\"width\""))
        assertEquals(next, WorkspaceCodec.decodeBackup(legacy))
        assertEquals(1, JSONObject(WorkspaceCodec.exportTemplate(reset)).getInt("schema"))
    }

    @Test fun invalidWidthOrMismatchedSchemaCannotChangeLayoutOnImport() {
        val hidden = plan.cards.first().copy(visible = false, width = CardWidth.Right)
        val sized = plan.copy(cards = listOf(hidden))
        val saved = WorkspaceCodec.encode(WorkspaceState(sized.id, listOf(sized)))
        val shared = WorkspaceCodec.exportTemplate(sized)
        reject { WorkspaceCodec.decodeBackup(JSONObject(saved).put("schema", 1).toString()) }
        reject { WorkspaceCodec.importTemplate(JSONObject(shared).put("schema", 1).toString()) }
        for (bad in listOf(null, true, 2, JSONObject.NULL, "auto", "Right", "right ", "wide", JSONObject())) {
            val root = JSONObject(saved)
            root.getJSONArray("workspaces").getJSONObject(0).card().put("width", bad)
            reject { WorkspaceCodec.decode(root.toString()) }
            reject { WorkspaceCodec.decodeBackup(root.toString()) }
            val template = JSONObject(shared)
            template.card().put("width", bad)
            reject { WorkspaceCodec.importTemplate(template.toString()) }
        }
        val damaged = JSONObject(saved)
        damaged.getJSONArray("workspaces").getJSONObject(0).card().getJSONObject("config").put("options", "bad")
        assertEquals(hidden.copy(options = OverviewOptions()), WorkspaceCodec.decode(damaged.toString()).active.cards.single())
        reject { WorkspaceCodec.decodeBackup(damaged.toString()) }
    }

    @Test fun pageActionsRoundTripWithoutContentIdentityOrGrants() {
        val id = "community.agenda/page.my-day"
        val original = WorkspaceState.migrate()
        val home = original.active.copy(actions = listOf("official.notice/open", id))
        val modules = ModuleSnapshot()
        val template = WorkspaceCodec.exportTemplate(home)
        val imported = WorkspaceCodec.importTemplate(template)
        assertEquals(home.actions, imported.actions)
        assertEquals(listOf(id), imported.missing(modules))
        assertTrue(imported.missing(modules, pages = setOf(id)).isEmpty())
        assertTrue(imported.usesPlugins())
        val saved = original.copy(workspaces = listOf(home))
        assertEquals(saved, WorkspaceCodec.decode(WorkspaceCodec.encode(saved)))
    }

    @Test fun missingStartIsInertAndTemplateCannotAutoOpenPayment() {
        val home = WorkspaceState.migrate().active
        val absent = "community.missing/view"
        val draft = home.copy(tabs = listOf(Workspace.HOME, absent, Workspace.MORE), start = absent)
        val restored = WorkspaceCodec.importTemplate(WorkspaceCodec.exportTemplate(draft))
        assertEquals(Workspace.HOME, restored.safeStart(com.sh1roko.sdjupocket.modules.ModuleSnapshot()))
        assertTrue(absent in restored.tabs)
        val direct = home.copy(start = "official.card/pay")
        assertEquals(Workspace.HOME, WorkspaceCodec.importTemplate(WorkspaceCodec.exportTemplate(direct)).start)
    }

    @Test fun independentV1FixtureReadsWithoutPersonalIdentifiersOrLegacyAliases() {
        val raw = """
            {
              "schema": 1,
              "name": "上课日",
              "tabs": ["host.home", "official.schedule.view/week", "host.more"],
              "start": "host.home",
              "cards": [
                {
                  "instance": "c22c27c0-6773-4ecf-95a3-6245da6258bf",
                  "type": "official.schedule/day",
                  "visible": true,
                  "configVersion": 1,
                  "config": {"offset": 1, "options": "teacher"}
                }
              ],
              "actions": ["official.notice/open"]
            }
        """.trimIndent()
        val restored = WorkspaceCodec.importTemplate(raw)
        assertEquals("上课日", restored.name)
        assertEquals(OverviewItem.Schedule, restored.cards.single().item)
        assertEquals(1, restored.cards.single().offset)
        assertEquals("teacher", restored.cards.single().options.encode())
        assertFalse(raw.contains(restored.cards.single().instance))
        assertTrue(restored.missing(ModuleSnapshot()).isEmpty())
    }

    @Test fun publicTemplateAndPersonalSnapshotCannotBeConfused() {
        val personal = WorkspaceState(plan.id, listOf(plan))
        val backup = WorkspaceCodec.encode(personal)
        assertEquals(personal, WorkspaceCodec.decodeBackup(backup))
        reject { WorkspaceCodec.importTemplate(backup) }
        val raw = WorkspaceCodec.exportTemplate(plan)
        assertFalse(raw.contains(plan.id))
        assertTrue(plan.cards.none { raw.contains(it.instance) })
        assertFalse(JSONObject(raw).has("revision"))
        reject { WorkspaceCodec.decodeBackup(raw) }
        val first = WorkspaceCodec.importTemplate(raw)
        val again = WorkspaceCodec.importTemplate(raw)
        assertNotEquals(first.id, again.id)
        assertEquals(1L, first.revision)
        assertEquals(plan.name, again.name)
        assertEquals(plan.actions, first.actions)
        assertEquals(plan.tabs, first.tabs)
        assertEquals(plan.cards.map { it.options }, first.cards.map { it.options })
        assertEquals(plan.cards.map { it.visible }, first.cards.map { it.visible })
        val fileIds = plan.cards.indices.map { JSONObject(raw).card(it).getString("instance") }
        assertTrue(first.cards.none { it.instance in fileIds })
        WorkspaceState(first.id, listOf(first, again, plan)).validate()
    }

    @Test fun onlyPresentationDataCanCrossThePublicBoundary() {
        for (privateName in listOf("https://example.invalid/me", "宿舍 123456", "file:///private", "a@b.test", "<script>")) {
            val raw = WorkspaceCodec.exportTemplate(plan.copy(name = privateName))
            assertEquals("共享方案", JSONObject(raw).getString("name"))
            reject { WorkspaceCodec.importTemplate(template().put("name", privateName).toString()) }
        }
        for (field in listOf("account", "path", "image", "url", "script", "permission", "cache", "revision")) {
            reject { WorkspaceCodec.importTemplate(template().put(field, "private").toString()) }
            val cardField = template()
            cardField.card().put(field, true)
            reject { WorkspaceCodec.importTemplate(cardField.toString()) }
            val configField = template()
            configField.card().getJSONObject("config").put(field, "private")
            reject { WorkspaceCodec.importTemplate(configField.toString()) }
        }
        for (action in listOf("Account", "file:///app", "https://example.invalid", "official.notice/open?user=1")) {
            reject { WorkspaceCodec.importTemplate(template().put("actions", JSONArray().put(action)).toString()) }
        }
    }

    @Test fun missingComponentsKeepOnlyInertReferences() {
        val root = template()
        root.card().put("type", "example.unknown/item").put("configVersion", 7).put("config", JSONObject())
        root.getJSONArray("actions").put("example.unknown/open")
        val restored = WorkspaceCodec.importTemplate(root.toString())
        assertNull(restored.cards.first().item)
        assertEquals(7, restored.cards.first().configVersion)
        assertEquals(listOf("example.unknown/item", "example.unknown/open"), restored.missing(ModuleSnapshot()))
        root.card().getJSONObject("config").put("options", "seconds")
        reject { WorkspaceCodec.importTemplate(root.toString()) }
    }

    @Test fun localRepairNeverDowngradesAPluginWithUnknownOptions() {
        val root = JSONObject(WorkspaceCodec.encode(state))
        val card = root.getJSONArray("workspaces").getJSONObject(0).card()
        val type = "example.unknown/item"
        card.put("type", type).put("configVersion", 7).put("config", JSONObject())
        val loaded = WorkspaceCodec.decode(WorkspaceCodec.encode(WorkspaceCodec.decode(root.toString())))
        assertEquals(7, loaded.active.cards.first().configVersion)
        assertTrue(!loaded.active.cards.first().available(ModuleSnapshot(), setOf(type)))
        card.getJSONObject("config").put("future", true)
        reject { WorkspaceCodec.decode(root.toString()) }
        card.put("config", JSONObject()).put("configVersion", "1")
        reject { WorkspaceCodec.decode(root.toString()) }
    }

    @Test fun malformedConfigResetsOnlyThatInstanceLocallyAndFailsExternalPreflight() {
        val raw = WorkspaceCodec.encode(state)
        for (bad in listOf("unknown", "teacher", "seconds,seconds", 1, false, JSONObject.NULL)) {
            val json = JSONObject(raw)
            val broken = json.getJSONArray("workspaces").getJSONObject(0).card()
            broken.getJSONObject("config").put("options", bad)
            val loaded = WorkspaceCodec.decode(json.toString())
            val expected = state.active.cards.first().copy(options = OverviewOptions())
            assertEquals(expected, loaded.active.cards.first())
            assertEquals(state.active.cards.drop(1), loaded.active.cards.drop(1))
            reject { WorkspaceCodec.decodeBackup(json.toString()) }
            val shared = template()
            shared.card().getJSONObject("config").put("options", bad)
            reject { WorkspaceCodec.importTemplate(shared.toString()) }
        }
        val future = JSONObject(raw)
        future.getJSONArray("workspaces").getJSONObject(0).card(1).put("configVersion", 99)
        val loaded = WorkspaceCodec.decode(future.toString())
        assertEquals(state.active.cards.first(), loaded.active.cards.first())
        assertEquals(state.active.cards[1].copy(options = OverviewOptions()), loaded.active.cards[1])
    }

    @Test fun jsonTypesVersionsAndInstanceUniquenessAreStrict() {
        val saved = WorkspaceCodec.encode(state)
        reject { WorkspaceCodec.decode(JSONObject(saved).put("schema", 2).toString()) }
        reject { WorkspaceCodec.decode(JSONObject(saved).put("migrated", false).toString()) }
        reject { WorkspaceCodec.decode(JSONObject(saved).put("activeId", "missing").toString()) }
        val badRevision = JSONObject(saved)
        badRevision.getJSONArray("workspaces").getJSONObject(0).put("revision", "42")
        reject { WorkspaceCodec.decodeBackup(badRevision.toString()) }
        reject { WorkspaceCodec.importTemplate(template().put("schema", "1").toString()) }
        for (bad in listOf(2, "1", -1, true, JSONObject.NULL)) {
            val root = template()
            root.card(1).getJSONObject("config").put("offset", bad)
            reject { WorkspaceCodec.importTemplate(root.toString()) }
        }
        for ((field, value) in listOf("configVersion" to 2, "configVersion" to "1", "visible" to "false")) {
            val root = template()
            root.card().put(field, value)
            reject { WorkspaceCodec.importTemplate(root.toString()) }
        }
        val duplicate = template()
        duplicate.card().put("instance", duplicate.card(1).getString("instance"))
        reject { WorkspaceCodec.importTemplate(duplicate.toString()) }
    }

    @Test fun scanningOneDocumentNeverSkipsGapsOrReusesKeysAcrossLevels() {
        val raw = WorkspaceCodec.encode(state)
        val spaced = "\r\n  " + raw.replace(":", " \t: ").replace(",", " ,\n ") + "\r\n"
        assertEquals(state, WorkspaceCodec.decodeBackup(spaced))
        for (bad in listOf(
            "#$raw", "$raw!", "$raw\u0000", raw.replaceFirst(":", "/*gap*/:"),
            raw.replaceFirst(",", ",\u00a0"), raw.replaceFirst("true", "true."),
            raw.replaceFirst("\"schema\"", "\"\\u0073chema\""),
            raw.replaceFirst("\"visible\"", "\"visible\":true,\"visible\""),
            raw.replaceFirst("\"schema\":1", "\"schema\":01"),
        )) {
            assertNotEquals(raw, bad)
            reject { WorkspaceCodec.decode(bad) }
            reject { WorkspaceCodec.decodeBackup(bad) }
            assertEquals(state, WorkspaceCodec.decode(raw))
        }
    }

    @Test fun truncatedEscapedTextIsRejectedWithoutRescanningEveryQuote() {
        val incomplete = "{\"name\":\"" + "\\\"".repeat(24_000)
        reject { WorkspaceCodec.importTemplate(incomplete) }
        reject { WorkspaceCodec.decodeBackup(incomplete) }
        reject { WorkspaceCodec.decode(incomplete) }
    }

    @Test fun parserBoundsDepthBytesAndRejectsDuplicateKeysOrTrailingData() {
        val raw = WorkspaceCodec.exportTemplate(plan)
        val deep = "[".repeat(2000) + "]".repeat(2000)
        for (invalid in listOf(
            raw + "{}", raw + "garbage", raw.dropLast(1),
            raw.replaceFirst("{", """{"schema":1,"""),
            raw.replaceFirst("{", """{"unexpected":""" + deep + ","),
            raw.replaceFirst("{", "{/* comment */"),
            raw.replaceFirst("{", "{'schema':1,"),
            raw + " ".repeat(WorkspaceCodec.MAX_TEMPLATE_BYTES),
        )) reject { WorkspaceCodec.importTemplate(invalid) }
        reject { WorkspaceCodec.decode(" ".repeat(WorkspaceCodec.MAX_BYTES + 1)) }
    }
}
