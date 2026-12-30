package com.sh1roko.sdjupocket.extensions

import java.nio.charset.CharacterCodingException

fun ByteArray.pluginUtf8(): String = try {
    decodeToString(throwOnInvalidSequence = true)
} catch (_: CharacterCodingException) {
    throw IllegalArgumentException("插件文件必须使用 UTF-8 编码")
}

class PluginObject(private val fields: Map<String, Any>) {
    val keys: Set<String> get() = fields.keys

    fun only(vararg allowed: String) {
        require(fields.keys.all { it in allowed }) { "插件包含不支持的字段" }
    }

    operator fun contains(key: String) = fields.containsKey(key)
    fun obj(key: String) = fields[key] as? PluginObject ?: invalid(key)
    fun list(key: String) = fields[key] as? List<*> ?: invalid(key)
    fun string(key: String) = fields[key] as? String ?: invalid(key)
    fun int(key: String) = fields[key] as? Int ?: invalid(key)
    fun long(key: String): Long = when (val value = fields[key]) {
        is Int -> value.toLong()
        is Long -> value
        else -> invalid(key)
    }
    private fun invalid(key: String): Nothing = throw IllegalArgumentException("插件字段缺失或类型错误（$key）")
}

/**
 * The Android and desktop org.json parsers disagree on duplicate keys and coercions.
 * API 1 uses only objects, arrays, strings and unsigned integers. Bound recursion before
 * constructing values and compare decoded keys, including names spelled with escapes.
 */
class PluginJson(private val raw: String, private val maxStringLength: Int = 512) {
    private var cursor = 0
    private var values = 0

    fun parse(): PluginObject = parse(allowLong = false)

    /** Opt in for contracts carrying epoch milliseconds. Existing manifests still reject oversized Ints. */
    fun parse(allowLong: Boolean): PluginObject {
        val root = value(1, allowLong) as? PluginObject ?: invalid()
        whitespace()
        if (cursor != raw.length) invalid()
        return root
    }

    private fun value(depth: Int, allowLong: Boolean): Any {
        if (depth > 34 || ++values > 4096) invalid()
        whitespace()
        return when (raw.getOrNull(cursor) ?: invalid()) {
            '{' -> {
                cursor++
                val fields = mutableMapOf<String, Any>()
                if (!take('}')) {
                    do {
                        whitespace()
                        val key = string()
                        if (key in fields || !take(':')) invalid()
                        fields[key] = value(depth + 1, allowLong)
                    } while (take(','))
                    if (!take('}')) invalid()
                }
                PluginObject(fields)
            }
            '[' -> {
                cursor++
                val items = mutableListOf<Any>()
                if (!take(']')) {
                    do {
                        items += value(depth + 1, allowLong)
                    } while (take(','))
                    if (!take(']')) invalid()
                }
                items
            }
            '"' -> string()
            in '0'..'9' -> {
                val start = cursor++
                if (raw[start] != '0') {
                    while (cursor < raw.length && raw[cursor] in '0'..'9') cursor++
                }
                val number = raw.substring(start, cursor)
                number.toIntOrNull() ?: number.takeIf { allowLong }?.toLongOrNull() ?: invalid()
            }
            else -> invalid()
        }
    }

    private fun string(): String {
        if (raw.getOrNull(cursor++) != '"') invalid()
        val result = StringBuilder()
        while (cursor < raw.length) {
            when (val char = raw[cursor++]) {
                '"' -> return result.toString()
                '\\' -> result.append(escape())
                in '\u0000'..'\u001f' -> invalid()
                else -> result.append(char)
            }
            if (result.length > maxStringLength) invalid()
        }
        invalid()
    }

    private fun escape(): Char = when (val char = raw.getOrNull(cursor++) ?: invalid()) {
        '"', '\\', '/' -> char
        'b' -> '\b'
        'f' -> '\u000c'
        'n' -> '\n'
        'r' -> '\r'
        't' -> '\t'
        'u' -> {
            var code = 0
            repeat(4) {
                val digit = raw.getOrNull(cursor++) ?: invalid()
                if (digit !in "0123456789abcdefABCDEF") invalid()
                code = code * 16 + digit.digitToInt(16)
            }
            code.toChar()
        }
        else -> invalid()
    }

    private fun whitespace() {
        while (cursor < raw.length && raw[cursor] in " \n\t\r") cursor++
    }

    private fun take(char: Char): Boolean {
        whitespace()
        if (raw.getOrNull(cursor) != char) return false
        cursor++
        return true
    }

    private fun invalid(): Nothing = throw IllegalArgumentException("插件 JSON 格式或复杂度不符合要求")
}
