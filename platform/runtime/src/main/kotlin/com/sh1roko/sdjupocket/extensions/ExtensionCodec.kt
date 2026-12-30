package com.sh1roko.sdjupocket.extensions

import com.sh1roko.sdjupocket.platform.runtime.ExtensionSpec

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
        manifest.only("format", "kind", "id", "name", "version", "provides", "requires",
            "dependencies", "permissions", "entry")
        require(manifest.int("format") == 1 && manifest.string("kind") == "extension" &&
            manifest.string("entry") == "main.js") { "不支持此扩展格式或入口" }

        val id = manifest.string("id")
        require(validId(id) && !id.startsWith("host.") && !id.startsWith("official.")) {
            "插件标识无效或使用了保留名称"
        }
        val name = manifest.string("name")
        require(validName(name)) { "插件名称无效，请检查长度、首尾空白和不可见字符" }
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
        return ExtensionSpec(
            id = id, name = name, version = version, provides = provides, requires = requires,
            dependencies = dependencies, permissions = manifest.items("permissions", ::validId),
        )
    }

    private fun validId(value: String) = value.length <= 80 && identifier.matches(value)

    private fun validCapability(value: String) =
        validId(value.substringBefore('@')) && major.matches(value.substringAfter('@', ""))

    private fun validName(value: String): Boolean {
        if (value.length !in 1..48 || value.trim() != value) return false
        var index = 0
        while (index < value.length) {
            val point = value.codePointAt(index)
            when (Character.getType(point)) {
                Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt(),
                Character.CONTROL.toInt(), Character.FORMAT.toInt(), Character.SURROGATE.toInt() -> return false
            }
            index += Character.charCount(point)
        }
        return true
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
