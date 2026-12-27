package com.sh1roko.sdjupocket.workspace

import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Public templates and private, revisioned snapshots intentionally have distinct wire formats. */
internal object WorkspaceCodec {
    const val MAX_BYTES = 1024 * 1024
    const val MAX_TEMPLATE_BYTES = 64 * 1024
    private const val SCHEMA = 1

    fun encode(state: WorkspaceState): String {
        state.validate()
        return JSONObject()
            .put("schema", SCHEMA)
            .put("migrated", true)
            .put("activeId", state.activeId)
            .put("workspaces", JSONArray(state.workspaces.map { it.toJson(template = false) }))
            .toString().bounded(MAX_BYTES)
    }

    /** Local reading can repair an individual card. Structural damage must reach the snapshot fallback. */
    fun decode(raw: String): WorkspaceState = readState(raw, repair = true)

    fun decodeBackup(raw: String): WorkspaceState = readState(raw, repair = false)

    private fun readState(raw: String, repair: Boolean): WorkspaceState {
        val root = parse(raw, MAX_BYTES)
        root.allowOnly("schema", "migrated", "activeId", "workspaces")
        require(root.opt("schema") == SCHEMA && root.opt("migrated") == true)
        val workspaces = root.list("workspaces", WorkspaceState.MAX_WORKSPACES) {
            it.obj().workspace(template = false, repair = repair)
        }
        return WorkspaceState(root.string("activeId"), workspaces).also { it.validate() }
    }

    private val displayName = Regex("""[\p{L}\p{Nd} _()（）·-]+""")
    private val longNumber = Regex("""\p{Nd}{6}""")
    private fun publicName(name: String): String =
        name.takeIf { displayName.matches(it) && !longNumber.containsMatchIn(it) } ?: "共享方案"

    fun exportTemplate(workspace: Workspace): String {
        workspace.validate()
        // File-local instance IDs do not reveal a stable personal ID across exports.
        return workspace.duplicate(publicName(workspace.name)).toJson(template = true)
            .put("schema", SCHEMA).toString().bounded(MAX_TEMPLATE_BYTES)
    }

    fun importTemplate(raw: String): Workspace {
        val root = parse(raw, MAX_TEMPLATE_BYTES)
        require(root.opt("schema") == SCHEMA)
        val template = root.workspace(template = true, repair = false)
        require(template.name == publicName(template.name))
        // Importing a layout must not open a payment credential on the next launch.
        return template.duplicate(template.name).let {
            if (it.start == "official.card/pay") it.copy(start = Workspace.HOME) else it
        }
    }

    private fun Workspace.toJson(template: Boolean) = JSONObject().apply {
        if (!template) {
            put("id", id)
            put("revision", revision)
        }
        put("name", name)
        put("tabs", JSONArray(tabs))
        put("start", start)
        put("actions", JSONArray(actions))
        put("cards", JSONArray(cards.map { card ->
            val config = JSONObject()
            if (card.item == OverviewItem.Schedule) config.put("offset", card.offset)
            val flags = card.options.encode()
            if (flags.isNotEmpty()) config.put("options", flags)
            JSONObject()
                .put("instance", card.instance)
                .put("type", card.type)
                .put("visible", card.visible)
                .put("configVersion", card.configVersion)
                .put("config", config)
        }))
    }

    private fun JSONObject.workspace(template: Boolean, repair: Boolean): Workspace {
        if (template) allowOnly("schema", "name", "tabs", "start", "actions", "cards")
        else allowOnly("id", "revision", "name", "tabs", "start", "actions", "cards")
        return Workspace(
            id = if (template) java.util.UUID.randomUUID().toString() else string("id"),
            name = string("name"),
            revision = if (template) 1 else when (val value = opt("revision")) {
                is Int -> value.toLong()
                is Long -> value
                else -> throw IllegalArgumentException("修订号无效")
            },
            tabs = list("tabs", Workspace.MAX_TABS) { requireNotNull(it as? String) },
            start = string("start"),
            actions = list("actions", Workspace.MAX_ACTIONS) { requireNotNull(it as? String) },
            cards = list("cards", Workspace.MAX_CARDS) { it.obj().card(repair) },
        ).also { it.validate() }
    }

    private fun JSONObject.card(repair: Boolean): WorkspaceCard {
        allowOnly("instance", "type", "visible", "configVersion", "config")
        val base = WorkspaceCard(
            instance = string("instance"),
            type = string("type"),
            visible = requireNotNull(opt("visible") as? Boolean),
        )
        base.validate()
        // Only built-ins have repairable local options. Never reinterpret a damaged
        // or future extension payload as permission to activate today's component.
        if (base.item == null) {
            require(opt("config").obj().length() == 0)
            return base.copy(configVersion = requireNotNull(opt("configVersion") as? Int)).also { it.validate() }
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
    private val token = Regex(
        """[ \r\n\t]+|[{}\[\]:,]|true|false|null|-?(?:0|[1-9][0-9]{0,18})|""" +
            """"(?:[^"\\\x00-\x1f]|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*+"""",
    )
    private val field = Regex(""""[a-zA-Z]+"""")
    private fun parse(raw: String, limit: Int): JSONObject {
        raw.bounded(limit)
        val levels = ArrayDeque<MutableSet<String>>()
        var previous = ""
        var index = 0
        while (index < raw.length) {
            val match = requireNotNull(token.matchAt(raw, index))
            index = match.range.last + 1
            val value = match.value
            if (value.first().isWhitespace()) continue
            if (levels.isEmpty()) require(previous.isEmpty() && value == "{")
            when (value) {
                "[", "{" -> {
                    require(levels.size < 6)
                    levels.addLast(mutableSetOf())
                }
                "]", "}" -> {
                    require(previous != ",")
                    levels.removeLast()
                }
                ":" -> require(field.matches(previous) && levels.last().add(previous))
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
