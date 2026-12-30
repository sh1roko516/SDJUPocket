package com.sh1roko.sdjupocket.extensions

import com.sh1roko.sdjupocket.platform.runtime.ExtensionSetting
import com.sh1roko.sdjupocket.platform.runtime.ExtensionSpec
import com.sh1roko.sdjupocket.platform.runtime.SessionRequest
import com.sh1roko.sdjupocket.platform.runtime.validExtensionLabel

/** Reads untrusted declarations. No JavaScript is evaluated and no capability is granted. */
object ExtensionCodec {
    private val identifier = Regex("""[a-z][a-z0-9-]*(?:\.[a-z][a-z0-9-]*)+""")
    private val major = Regex("[1-9][0-9]{0,3}")
    private val release = Regex("""(?:0|[1-9][0-9]{0,3})(?:\.(?:0|[1-9][0-9]{0,3})){2}""")

    fun decode(bytes: ByteArray): ExtensionSpec {
        val files = PluginArchive(bytes).files(extension = true)
        // The archive profile requires exactly two distinct, fixed paths.
        val script = files.getValue("main.js")
        require(!script.startsWith('\uFEFF') && script.any { !it.isWhitespace() && it != '\u0085' }) {
            "main.js 须为非空的 UTF-8 源码，不能带 BOM"
        }
        val manifest = PluginJson(files.getValue("manifest.json")).parse()
        val format = manifest.int("format")
        require(format in 1..6 && manifest.string("kind") == "extension" &&
            manifest.string("entry") == "main.js") { "不支持此扩展格式或入口" }
        val common = arrayOf("format", "kind", "id", "name", "version", "provides", "requires",
            "dependencies", "permissions", "entry")
        when (format) {
            1 -> manifest.only(*common)
            2 -> manifest.only(*common, "settings", "inputs", "samples")
            3, 4 -> manifest.only(*common, "settings", "inputs", "samples", "execution")
            5, 6 -> manifest.only(*common, "settings", "inputs", "samples", "execution", "requests")
        }

        val id = manifest.string("id")
        require(validId(id) && !id.startsWith("host.") && !id.startsWith("official.")) {
            "插件标识无效或使用了保留名称"
        }
        val name = manifest.string("name")
        require(validExtensionLabel(name)) { "插件名称无效，请检查长度、首尾空白和不可见字符" }
        val version = manifest.string("version")
        require(release.matches(version)) { "插件版本号无效" }
        val provides = manifest.items("provides", ::validCapability)
        val requires = manifest.items("requires", ::validCapability)
        require(provides.none { it in requires }) { "插件不能依赖自身提供的能力" }
        val deps = manifest.obj("dependencies")
        require(deps.keys.size <= 16) { "插件依赖数量超出上限" }
        val dependencies = deps.keys.associateWith { dependency ->
            require(validId(dependency) && dependency != id) { "插件依赖标识无效或指向自身" }
            deps.string(dependency).also { require(release.matches(it)) { "依赖版本号无效" } }
        }
        val permissions = manifest.items("permissions", ::validId)
        // Both ends of this service handle personal data. It cannot be combined with
        // persistent storage, forwarding to a third plugin, or a school network request.
        val records = "chaoxing.records.read@1"
        val adapter = "chaoxing.account.read"
        val reader = "chaoxing.records.read"
        if (format >= 3 && (records in provides || records in requires || reader in permissions || adapter in permissions)) {
            require(format == 6 && dependencies.isEmpty() && (
                permissions == listOf(adapter) && provides == listOf(records) && requires.isEmpty() ||
                    permissions == listOf(reader) && requires == listOf(records) && provides.isEmpty()
                )) { "学习记录仅供独立的只读适配器或学习页面使用" }
        }
        val sourceModes = mutableMapOf<String, String>()
        val inputs = if (format == 1) emptyMap() else manifest.labels("inputs", requires, "title", 48, sourceModes)
        if (sourceModes.isNotEmpty()) {
            require(format in setOf(4, 6) && sourceModes.size == inputs.size &&
                permissions.all { it == "local.storage" }) {
                "可试读插件必须为所有输入声明模式，仅允许申请私有存储权限"
            }
        }
        val samples = if (format == 1) emptyMap() else manifest.labels("samples", provides, "preview", 120)
        val execution = if (format >= 3) manifest.string("execution") else null
        if (format >= 3) {
            require('\u0000' !in script) { "可执行插件的 main.js 不能包含原始 U+0000 字符" }
        }
        if (format == 3) {
            require(execution == "compute@1") { "格式 3 仅支持 compute@1" }
            require(permissions.isEmpty() && dependencies.isEmpty() && provides.isEmpty() &&
                requires.isEmpty() && inputs.isEmpty() && samples.isEmpty()) {
                "纯计算插件不能声明权限、依赖、服务或来源"
            }
        }
        val requests = if (format >= 5) manifest.requests(dependencies.keys, provides + requires) else emptyList()
        if (format >= 4) {
            val contract = if (format == 6) "page@1" else "service@1"
            require(execution == contract) { "格式 $format 仅支持 $contract" }
            require(permissions.all { it == "local.storage" || it == "local.events" || it == "school.query" ||
                it == "school.action" || it == adapter || it == reader }) {
                "插件包含不支持的权限"
            }
            require(format != 5 || requests.isNotEmpty()) { "格式 5 必须声明学校查询" }
            require(("school.query" in permissions) == requests.any { it.mode == "query" }) {
                "school.query 权限须与学校查询声明一致"
            }
            val actions = requests.filter { it.mode == "action" }
            require(("school.action" in permissions) == actions.isNotEmpty()) {
                "school.action 权限须与学校操作声明一致"
            }
            if (actions.isNotEmpty()) {
                require(format == 6 && provides.isEmpty() && requires.isEmpty() &&
                    permissions.toSet() == setOf("school.query", "school.action")) {
                    "学校操作仅限独立页面，不能混用其他能力"
                }
                require(actions.all { action ->
                    requests.any { it.session == action.session && it.mode == "query" }
                }) { "学校操作须同时声明对应会话的查询" }
            }
            // labels() already rejects duplicate and undeclared capabilities.
            require(inputs.size == requires.size && samples.size == provides.size) {
                "格式 $format 必须为每项所需能力注册输入，并为每项提供能力注册试读"
            }
        }
        return ExtensionSpec(
            id = id, name = name, version = version, provides = provides, requires = requires,
            dependencies = dependencies, permissions = permissions,
            settings = if (format == 1) emptyList() else manifest.settings(),
            inputs = inputs, samples = samples, execution = execution,
            requests = requests, sourceModes = sourceModes,
        )
    }

    private fun PluginObject.requests(dependencies: Set<String>, services: List<String>): List<SessionRequest> {
        val rows = list("requests")
        require(rows.size <= 8) { "最多可声明 8 项会话请求" }
        val providers = mutableMapOf<String, String>()
        val operations = mutableSetOf<Pair<String, String>>()
        return rows.map { row ->
            require(row is PluginObject) { "会话请求必须是对象" }
            row.only("provider", "session", "operation", "mode")
            val provider = row.string("provider")
            val session = row.string("session")
            val operation = row.string("operation")
            require(provider in dependencies) { "会话提供者须在依赖中声明" }
            require(validCapability(session) && session !in services) { "会话能力无效或与普通服务重复" }
            require(validId(operation)) { "会话操作标识无效" }
            require(providers.getOrPut(session) { provider } == provider) { "同一会话只能指定一个提供者" }
            require(operations.add(session to operation)) { "会话操作重复" }
            val mode = if ("mode" in row.keys) row.string("mode") else "query"
            require(mode == "query" || mode == "action") { "学校请求模式无效" }
            SessionRequest(provider, session, operation, mode)
        }
    }

    private fun validId(value: String) = value.length <= 80 && identifier.matches(value)

    private fun validCapability(value: String) =
        validId(value.substringBefore('@')) && major.matches(value.substringAfter('@', ""))

    private fun PluginObject.settings(): List<ExtensionSetting> {
        val declarations = list("settings")
        require(declarations.size <= 16) { "插件设置数量超出上限" }
        val keys = mutableSetOf<String>()
        return declarations.map { item ->
            require(item is PluginObject) { "插件设置必须是对象" }
            val key = item.string("key")
            require(keys.add(key)) { "插件设置标识重复" }
            val title = item.string("title")
            val type = item.string("type")
            val default = item.string("default")
            when (type) {
                "choice" -> {
                    item.only("key", "title", "type", "default", "options")
                    val options = item.list("options").map {
                        require(it is String) { "设置选项必须是字符串" }
                        it
                    }
                    ExtensionSetting(key, title, type, default, options = options)
                }
                "range" -> {
                    item.only("key", "title", "type", "default", "min", "max", "step")
                    ExtensionSetting(key, title, type, default,
                        min = item.int("min"), max = item.int("max"), step = item.int("step"))
                }
                else -> {
                    item.only("key", "title", "type", "default")
                    ExtensionSetting(key, title, type, default)
                }
            }
        }
    }

    private fun PluginObject.labels(
        field: String,
        capabilities: List<String>,
        label: String,
        limit: Int,
        modes: MutableMap<String, String>? = null,
    ): Map<String, String> {
        val declarations = list(field)
        require(declarations.size <= 8) { "插件声明数量超出上限（$field）" }
        val result = linkedMapOf<String, String>()
        for (item in declarations) {
            require(item is PluginObject) { "插件声明必须是对象（$field）" }
            val capability = item.string("capability")
            if (modes != null && "mode" in item.keys) {
                item.only("capability", label, "mode")
                val mode = item.string("mode")
                require(mode == "single" || mode == "multiple") { "不支持的来源模式" }
                modes[capability] = mode
            } else item.only("capability", label)
            val text = item.string(label)
            require(capability in capabilities && capability !in result && validExtensionLabel(text, limit)) {
                "插件声明无效、重复或引用了未声明的能力（$field）"
            }
            result[capability] = text
        }
        return result
    }

    private fun PluginObject.items(key: String, valid: (String) -> Boolean): List<String> {
        val values = list(key)
        require(values.size <= 32) { "插件声明数量超出上限（$key）" }
        val seen = mutableSetOf<String>()
        return values.map {
            require(it is String && valid(it) && seen.add(it)) { "插件声明无效或重复（$key）" }
            it
        }
    }
}
