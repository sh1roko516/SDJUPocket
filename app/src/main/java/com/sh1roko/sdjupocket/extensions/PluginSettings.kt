package com.sh1roko.sdjupocket.extensions

/** Values use a closed string vocabulary. No expressions, templates or host actions. */
internal enum class SettingKind(val wire: String) {
    Toggle("toggle"), Choice("choice"), Text("text");

    companion object {
        fun parse(raw: String): SettingKind =
            requireNotNull(entries.find { it.wire == raw }) { "插件设置类型不受支持" }
    }
}

internal data class SettingValue(val kind: SettingKind, val value: String) {
    override fun toString() = "SettingValue(${kind.wire})"
}

/** An author label alone cannot identify an installation. A file update keeps the first
 * preference-bearing digest through confirmed upgrades. A signed catalog uses its signing identity. An unsigned
 * catalog scopes preferences to the exact package and current subscription. */
internal data class SettingsOrigin(val source: String, val digest: String, val issuer: String = "file:$digest") {
    fun accepts(other: SettingsOrigin): Boolean =
        source == other.source && (issuer == other.issuer ||
            // A restored file B may have originally been upgraded from A. After accepting B → C,
            // the new chain starts at B and can still display values saved in those exact bytes.
            (issuer.startsWith("file:") && other.issuer.startsWith("file:") &&
                (digest == other.digest || issuer == "file:${other.digest}")))

    fun validate() {
        require(PluginCodec.validSource(source) && sha256.matches(digest))
        require(issuer.substringBefore(':') in setOf("file", "catalog") && sha256.matches(issuer.substringAfter(':')))
    }

    private companion object {
        val sha256 = Regex("[a-f0-9]{64}")
    }
}

internal data class SavedCardPreferences(val origin: SettingsOrigin, val choices: CardPreferences) {
    fun validate() {
        origin.validate()
        choices.validate()
    }
}

/** Durable user choices. Validate even when the package is not installed, e.g. during restore. */
internal data class CardPreferences(val version: Int, val values: Map<String, SettingValue>) {
    fun validate() {
        require(version > 0 && values.size in 1..MAX_FIELDS)
        for ((id, saved) in values) {
            require(validKey(id))
            when (saved.kind) {
                SettingKind.Toggle -> require(saved.value == "on" || saved.value == "off")
                SettingKind.Choice -> require(validKey(saved.value))
                SettingKind.Text -> PluginCodec.label(saved.value, MAX_TEXT)
            }
        }
    }

    companion object {
        const val MAX_FIELDS = 8
        const val MAX_TEXT = 80
        private val key = Regex("[a-z][a-z0-9_-]{0,31}")
        fun validKey(id: String): Boolean = key.matches(id)
    }
}

internal data class SettingField(
    val id: String,
    val kind: SettingKind,
    val label: String,
    val initial: String,
    val options: Map<String, String> = emptyMap(),
) {
    fun accepts(value: String): Boolean = when (kind) {
        SettingKind.Toggle -> value == "on" || value == "off"
        SettingKind.Choice -> value in options
        SettingKind.Text -> try {
            PluginCodec.label(value, CardPreferences.MAX_TEXT)
            true
        } catch (_: IllegalArgumentException) {
            false
        }
    }
}

internal data class PluginSettings(val version: Int, val fields: List<SettingField>) {
    private val byId = fields.associateBy { it.id }
    val defaults = fields.associate { it.id to it.initial }

    fun field(id: String) = requireNotNull(byId[id]) { "视图引用了本卡片未声明的设置" }

    /** Join by stable key and type, never by list position, label, or a value cast. */
    fun resolve(saved: CardPreferences?): SettingSelection {
        if (saved == null) return SettingSelection(defaults, false)
        val result = defaults.toMutableMap()
        var review = saved.version > version
        for ((id, choice) in saved.values) {
            val field = byId[id]
            if (field == null || field.kind != choice.kind || !field.accepts(choice.value)) review = true
            else result[id] = choice.value
        }
        // New fields require a version bump. Never reverse-migrate a configuration silently.
        if (saved.version == version && saved.values.size != fields.size) review = true
        return SettingSelection(result, review)
    }

    fun save(values: Map<String, String>): CardPreferences {
        require(values.keys == byId.keys)
        return CardPreferences(version, values.mapValues { (id, value) ->
            val field = field(id)
            require(field.accepts(value)) { "请核对卡片设置" }
            SettingValue(field.kind, value)
        }).also { it.validate() }
    }
}

internal data class SettingSelection(val values: Map<String, String>, val review: Boolean) {
    override fun toString() = "SettingSelection(review=$review)"
}

internal data class PluginDisplay(val root: PluginNode?, val review: Boolean = false)

/** Resolve visibility before discovering reads or links. An empty card still has a settings entry. */
internal fun PluginCard.display(saved: CardPreferences? = null): PluginDisplay {
    if (settings == null) return if (saved == null) PluginDisplay(root) else PluginDisplay(null, review = true)
    val choice = settings.resolve(saved)
    return if (choice.review) PluginDisplay(null, review = true) else PluginDisplay(root.resolve(choice.values))
}

private fun PluginNode.resolve(values: Map<String, String>): PluginNode? {
    fun visible(items: List<PluginNode>) = items.mapNotNull { it.resolve(values) }.takeIf { it.isNotEmpty() }
    return when (this) {
        is PluginNode.IfSetting -> if (values[field] == expected) visible(children)?.let(PluginNode::Group) else null
        is PluginNode.SettingText -> PluginNode.Text(values.getValue(field))
        is PluginNode.Group -> visible(children)?.let(PluginNode::Group)
        is PluginNode.Items -> visible(children)?.let(PluginNode::Items)
        else -> this
    }
}
