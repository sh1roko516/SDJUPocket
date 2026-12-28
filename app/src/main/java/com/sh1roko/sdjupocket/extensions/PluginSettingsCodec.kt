package com.sh1roko.sdjupocket.extensions

/** Only declarations from the current card can bind its view, even for a shared view file. */
internal fun PluginObject.settings(minApi: Int): PluginSettings? {
    if ("settings" !in this) return null
    require(minApi >= 4) { "卡片设置要求最低 API 版本为 4" }
    val spec = obj("settings")
    spec.only("version", "fields")
    val version = spec.int("version")
    require(version > 0) { "卡片配置版本必须为正整数" }
    val fields = spec.list("fields")
    require(fields.size in 1..CardPreferences.MAX_FIELDS) { "每张卡片可声明 1 至 8 个设置项" }
    val ids = mutableSetOf<String>()
    val labels = mutableSetOf<String>()
    return PluginSettings(version, fields.map { item ->
        require(item is PluginObject) { "卡片设置项格式无效" }
        val kind = SettingKind.parse(item.string("type"))
        val id = item.string("id")
        val title = PluginCodec.label(item.string("label"), 32)
        require(CardPreferences.validKey(id) && ids.add(id) && labels.add(title.trim())) {
            "卡片设置标识无效，或标识、标题重复"
        }
        val options = if (kind == SettingKind.Choice) {
            item.only("type", "id", "label", "default", "options")
            item.options()
        } else {
            item.only("type", "id", "label", "default")
            emptyMap()
        }
        SettingField(id, kind, title, item.string("default"), options).also {
            require(it.accepts(it.initial)) { "卡片设置默认值无效" }
        }
    })
}

private fun PluginObject.options(): Map<String, String> {
    val options = list("options")
    require(options.size in 2..6) { "单选设置需要 2 至 6 个选项" }
    val labels = mutableSetOf<String>()
    return buildMap {
        for (choice in options) {
            require(choice is PluginObject) { "单选设置格式无效" }
            choice.only("id", "label")
            val id = choice.string("id")
            val title = PluginCodec.label(choice.string("label"), 24)
            require(CardPreferences.validKey(id) && id !in this && labels.add(title.trim())) {
                "选项标识无效，或标识、标题重复"
            }
            put(id, title)
        }
    }
}
