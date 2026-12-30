package com.sh1roko.sdjupocket.workspace

import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.extensions.CardPreferences
import com.sh1roko.sdjupocket.extensions.SavedCardPreferences
import com.sh1roko.sdjupocket.extensions.SettingKind
import com.sh1roko.sdjupocket.extensions.SettingValue
import com.sh1roko.sdjupocket.extensions.SettingsOrigin
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Public templates and private, revisioned snapshots intentionally have distinct wire formats. */
internal object WorkspaceCodec {
    const val MAX_BYTES = 1024 * 1024
    const val MAX_TEMPLATE_BYTES = 64 * 1024
    private const val SCHEMA = 1
    private const val PRIVATE_SETTINGS = 2
    private const val SCHEDULE_VIEW = 3
    private const val NAVIGATION = 4
    private const val CARD_WIDTHS = 5
    private const val PRESENTATIONS = 6
    private const val TEMPLATE_CARD_WIDTHS = 2

    private val WorkspaceState.schema: Int get() = when {
        hasPresentations -> PRESENTATIONS
        hasCardWidths -> CARD_WIDTHS
        hasNavigation -> NAVIGATION
        hasScheduleView -> SCHEDULE_VIEW
        hasPluginSettings -> PRIVATE_SETTINGS
        else -> SCHEMA
    }

    private val Workspace.templateSchema: Int get() = if (hasCardWidths) TEMPLATE_CARD_WIDTHS else SCHEMA

    fun encode(state: WorkspaceState): String {
        state.validate()
        val schema = state.schema
        // Duplicating a large plan must not build 32 complete JSON trees before hitting the limit.
        // The active ID has already been constrained to an ASCII UUID by WorkspaceState.validate.
        return buildString {
            append("""{"schema":$schema,"migrated":true,"activeId":"${state.activeId}","workspaces":[""")
            var remaining = MAX_BYTES - length - 2
            for ((index, workspace) in state.workspaces.withIndex()) {
                if (index > 0) {
                    append(',')
                    remaining--
                }
                val item = workspace.toJson(template = false).toString()
                remaining -= item.toByteArray().size
                require(remaining >= 0)
                append(item)
            }
            append("]}")
        }
    }

    /** Local reading can repair an individual card. Structural damage must reach the snapshot fallback. */
    fun decode(raw: String): WorkspaceState = readState(raw, repair = true)

    fun decodeBackup(raw: String): WorkspaceState = readState(raw, repair = false)

    private fun readState(raw: String, repair: Boolean): WorkspaceState {
        val root = parse(raw, MAX_BYTES)
        root.allowOnly("schema", "migrated", "activeId", "workspaces")
        val schema = requireNotNull(root.opt("schema") as? Int)
        require(schema in SCHEMA..PRESENTATIONS && root.opt("migrated") == true)
        val workspaces = root.list("workspaces", WorkspaceState.MAX_WORKSPACES) {
            it.obj().workspace(template = false, repair = repair, allowSettings = schema >= PRIVATE_SETTINGS)
        }
        return WorkspaceState(root.string("activeId"), workspaces).also {
            // Recursively validate all plans, cards and settings once. Built-in card options
            // are also checked as they are read to support per-card repair of local files.
            it.validate()
            require(it.schema == schema)
        }
    }

    private val displayName = Regex("""[\p{L}\p{Nd} _()（）·-]+""")
    private val longNumber = Regex("""\p{Nd}{6}""")
    private fun publicName(name: String): String =
        name.takeIf { displayName.matches(it) && !longNumber.containsMatchIn(it) } ?: "共享方案"

    fun exportTemplate(workspace: Workspace): String {
        workspace.validate()
        // File-local instance IDs do not reveal a stable personal ID across exports.
        return workspace.duplicate(publicName(workspace.name)).toJson(template = true)
            .put("schema", workspace.templateSchema).toString().bounded(MAX_TEMPLATE_BYTES)
    }

    fun importTemplate(raw: String): Workspace {
        val root = parse(raw, MAX_TEMPLATE_BYTES)
        val template = root.workspace(template = true, repair = false).also { it.validate() }
        require(root.opt("schema") == template.templateSchema)
        require(template.name == publicName(template.name))
        // Importing a layout must not open a payment credential on the next launch.
        return template.duplicate(template.name).let {
            if (it.start == NavShortcut.PAYMENT) it.copy(start = Workspace.HOME) else it
        }
    }

    private fun Workspace.toJson(template: Boolean) = JSONObject().apply {
        if (!template) {
            put("id", id)
            put("revision", revision)
            if (pageSettings.isNotEmpty()) {
                put("pageSettings", JSONArray(pageSettings.map { (slot, preferences) ->
                    JSONObject().put("page", slot.page).put("card", slot.card).put("settings", preferences.toJson())
                }))
            }
            scheduleView?.let { put("scheduleView", it.origin.toJson().put("page", it.page)) }
            if (navigation.isNotEmpty()) {
                put("navigation", JSONArray(navigation.map { (key, shortcut) ->
                    JSONObject().put("id", key).put("targets", JSONArray(shortcut.targets)).apply {
                        shortcut.folder?.let { put("folder", it) }
                    }
                }))
            }
        }
        put("name", name)
        put("tabs", JSONArray(if (template) tabs.filterNot { it in navigation } else tabs))
        put("start", start)
        put("actions", JSONArray(actions))
        put("cards", JSONArray(cards.map { card ->
            // The public template format never accepts or emits private selections or free text.
            val config = if (template) JSONObject() else card.preferences?.toJson() ?: JSONObject()
            if (card.item == OverviewItem.Schedule) config.put("offset", card.offset)
            val flags = card.options.encode()
            if (flags.isNotEmpty()) config.put("options", flags)
            JSONObject()
                .put("instance", card.instance)
                .put("type", card.type)
                .put("visible", card.visible)
                .put("width", card.width.wire) // A null wire omits the key for Auto, preserving v1.
                .put("presentation", if (template) null else card.presentation?.let { it.origin.toJson().put("card", it.card) })
                .put("configVersion", card.configVersion)
                .put("config", config)
        }))
    }

    private fun SettingsOrigin.toJson() = JSONObject()
        .put("source", source)
        .put("digest", digest)
        .put("issuer", issuer)

    private fun JSONObject.origin() = SettingsOrigin(string("source"), string("digest"), string("issuer"))

    private fun SavedCardPreferences.toJson(): JSONObject = origin.toJson()
        .put("version", choices.version)
        .put("values", JSONArray(choices.values.map { (id, selection) ->
            JSONObject().put("id", id).put("type", selection.kind.wire).put("value", selection.value)
        }))

    private fun JSONObject.preferences(): SavedCardPreferences {
        allowOnly("source", "digest", "issuer", "version", "values")
        val origin = origin()
        val selections = list("values", CardPreferences.MAX_FIELDS) {
            val field = it.obj()
            field.allowOnly("id", "type", "value")
            field.string("id") to SettingValue(SettingKind.parse(field.string("type")), field.string("value"))
        }
        val unique = selections.toMap()
        require(selections.size == unique.size)
        val choices = CardPreferences(requireNotNull(opt("version") as? Int), unique)
        // Validate preferences at the enclosing state boundary, including unavailable pages.
        return SavedCardPreferences(origin, choices)
    }

    private fun JSONObject.pageSettings(): Map<PageCardKey, SavedCardPreferences> {
        if (!has("pageSettings")) return emptyMap()
        val entries = list("pageSettings", Workspace.MAX_PAGE_SETTINGS) {
            val record = it.obj()
            record.allowOnly("page", "card", "settings")
            val slot = PageCardKey(record.string("page"), record.string("card"))
            slot to record.opt("settings").obj().preferences()
        }
        return entries.toMap().also { require(entries.isNotEmpty() && it.size == entries.size) }
    }

    private fun JSONObject.scheduleView(): PagePreference? {
        if (!has("scheduleView")) return null
        val view = opt("scheduleView").obj()
        view.allowOnly("page", "source", "digest", "issuer")
        return PagePreference(view.string("page"), view.origin())
    }

    private fun JSONObject.navigation(): Map<String, NavShortcut> {
        if (!has("navigation")) return emptyMap()
        val entries = list("navigation", Workspace.MAX_TABS - 2) {
            val record = it.obj()
            record.allowOnly("id", "folder", "targets")
            record.string("id") to NavShortcut(
                folder = if (record.has("folder")) record.string("folder") else null,
                targets = record.list("targets", NavShortcut.MAX_TARGETS) { target -> requireNotNull(target as? String) },
            )
        }
        return entries.toMap().also { require(entries.isNotEmpty() && it.size == entries.size) }
    }

    private fun JSONObject.workspace(template: Boolean, repair: Boolean, allowSettings: Boolean = false): Workspace {
        if (template) allowOnly("schema", "name", "tabs", "start", "actions", "cards")
        else if (allowSettings) allowOnly(
            "id", "revision", "name", "tabs", "start", "actions", "cards", "pageSettings", "scheduleView", "navigation",
        )
        else allowOnly("id", "revision", "name", "tabs", "start", "actions", "cards")
        return Workspace(
            id = if (template) java.util.UUID.randomUUID().toString() else string("id"),
            name = string("name"),
            revision = if (template) 1L else revisionNumber(),
            tabs = list("tabs", Workspace.MAX_TABS) { requireNotNull(it as? String) },
            start = string("start"),
            actions = list("actions", Workspace.MAX_ACTIONS) { requireNotNull(it as? String) },
            cards = list("cards", Workspace.MAX_CARDS) { it.obj().card(repair, allowSettings) },
            pageSettings = if (allowSettings) pageSettings() else emptyMap(),
            scheduleView = scheduleView(),
            navigation = navigation(),
        )
    }

    private fun JSONObject.revisionNumber(): Long {
        val number = opt("revision")
        require(number is Int || number is Long) { "修订号无效" }
        return (number as Number).toLong()
    }

    private fun JSONObject.card(repair: Boolean, allowSettings: Boolean): WorkspaceCard {
        allowOnly("instance", "type", "visible", "width", "configVersion", "config", "presentation")
        val base = WorkspaceCard(
            instance = string("instance"),
            presentation = if (has("presentation")) {
                require(allowSettings)
                val view = opt("presentation").obj()
                view.allowOnly("card", "source", "digest", "issuer")
                CardPresentation(view.string("card"), view.origin())
            } else null,
            type = string("type"),
            visible = requireNotNull(opt("visible") as? Boolean),
            width = if (has("width")) {
                val wire = string("width")
                requireNotNull(CardWidth.entries.find { it.wire == wire })
            } else CardWidth.Auto,
        )
        base.validate()
        // Only built-ins have repairable local options. Never reinterpret a damaged
        // or future extension payload as permission to activate today's component.
        if (base.item == null) {
            val config = opt("config").obj()
            require(allowSettings || config.length() == 0)
            return base.copy(
                configVersion = requireNotNull(opt("configVersion") as? Int),
                preferences = if (config.length() == 0) null else config.preferences(),
            )
        }
        return try {
            val config = opt("config").obj()
            when (base.item) {
                OverviewItem.Schedule -> config.allowOnly("offset", "options")
                else -> config.allowOnly("options")
            }
            val flags = if (config.has("options")) config.string("options") else ""
            val options = try {
                OverviewOptions.decode(flags)
            } catch (_: NoSuchElementException) {
                throw IllegalArgumentException("卡片选项无效")
            }
            base.copy(
                configVersion = requireNotNull(opt("configVersion") as? Int),
                options = options,
                offset = if (config.has("offset")) requireNotNull(config.opt("offset") as? Int) else 0,
            ).also { it.validate() }
        } catch (invalid: IllegalArgumentException) {
            if (!repair) throw invalid
            base
        }
    }

    // Android's getString/getInt/getBoolean accept coercions. Inspect the original JSON types instead.
    private fun Any?.obj() = requireNotNull(this as? JSONObject)
    private fun JSONObject.string(key: String) = requireNotNull(opt(key) as? String)

    private fun JSONObject.allowOnly(vararg names: String) {
        require(keys().asSequence().all { it in names })
    }

    private inline fun <T> JSONObject.list(key: String, max: Int, read: (Any?) -> T): List<T> {
        val values = requireNotNull(opt(key) as? JSONArray)
        require(values.length() <= max)
        return List(values.length()) { read(values.opt(it)) }
    }

    private fun String.bounded(limit: Int): String {
        require(length in 1..limit && toByteArray().size <= limit)
        return this
    }

    // Android org.json accepts duplicate names and non-JSON syntax. Bound nesting before recursion,
    // and require unambiguous keys and a single root object on Android and the JVM alike.
    // Group 1 matches a valid token. The last alternative consumes one invalid character
    // instead of letting find() restart inside a truncated string at every escaped quote.
    private val token = Regex(
        """([ \r\n\t]+|[{}\[\]:,]|true|false|null|-?(?:0|[1-9][0-9]{0,18})|""" +
            """"(?:[^"\\\x00-\x1f]|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*+")|[\s\S]""",
    )
    private val field = Regex(""""[a-zA-Z]+"""")
    private fun parse(raw: String, limit: Int): JSONObject {
        raw.bounded(limit)
        val levels = ArrayDeque<MutableSet<String>>()
        var previous = ""
        // On Android, a new matcher for every token can repeatedly copy the whole input
        // into ICU. Reuse one per document, keeping the anchored matchAt semantics.
        val matcher = token.toPattern().matcher(raw)
        val keyMatcher = field.toPattern().matcher("")
        while (matcher.find()) {
            val value = requireNotNull(matcher.group(1))
            if (value.first().isWhitespace()) continue
            if (levels.isEmpty()) require(previous.isEmpty() && value == "{")
            when (value) {
                "[", "{" -> {
                    // Private settings add a bounded values array and one object per field.
                    require(levels.size < 8)
                    levels.addLast(mutableSetOf())
                }
                "]", "}" -> {
                    require(previous != ",")
                    levels.removeLast()
                }
                ":" -> require(keyMatcher.reset(previous).matches() && levels.last().add(previous))
                "," -> Unit
                else -> {
                    require(previous == "{" || previous == "[" || previous == ":" || previous == ",")
                    require(value.length <= 1024)
                }
            }
            previous = value
        }
        require(levels.isEmpty() && previous == "}")
        return try {
            JSONObject(raw)
        } catch (_: JSONException) {
            throw IllegalArgumentException("工作区文件格式无效")
        }
    }
}
