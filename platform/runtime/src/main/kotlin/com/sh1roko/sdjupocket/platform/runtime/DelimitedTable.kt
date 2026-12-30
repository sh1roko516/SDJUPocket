package com.sh1roko.sdjupocket.platform.runtime

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.CharacterCodingException
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeParseException

/** Backups carry modified UTF-8 and do not pass through the CSV reader. Validate both paths here. */
fun String.validTableField(): Boolean {
    if (length > 160 || trim() != this) return false
    var i = 0
    while (i < length) {
        val code = codePointAt(i)
        when (Character.getType(code)) {
            Character.CONTROL.toInt(), Character.FORMAT.toInt(), Character.LINE_SEPARATOR.toInt(),
            Character.PARAGRAPH_SEPARATOR.toInt(), Character.SURROGATE.toInt() -> return false
        }
        i += Character.charCount(code)
    }
    return true
}

/** A consumer declares the fields it needs. No provider receives a URI, context or handle. */
data class TableField(
    val id: String, val title: String, val required: Boolean = true, val aliases: List<String> = emptyList(),
)

class TableRow internal constructor(private val values: Map<String, String>) {
    operator fun get(id: String): String = values.getValue(id)

    fun date(id: String = "date"): LocalDate {
        val text = get(id)
        val parsed = try { LocalDate.parse(text) } catch (_: DateTimeParseException) { null }
        require(parsed != null && text.length == 10 && parsed.year in 1..9999) { "日期请使用 yyyy-MM-dd，例如 2026-09-01" }
        return parsed
    }

    fun time(id: String): LocalTime {
        val text = get(id)
        val parsed = try { LocalTime.parse(text) } catch (_: DateTimeParseException) { null }
        require(parsed != null && text.length == 5) { "时间请使用 24 小时制 HH:mm，例如 08:10" }
        return parsed
    }
}

data class TablePreview<T : Any>(val records: List<T>, val duplicates: Int)

/** Only these locally generated errors are suitable for the picker UI. */
class TableFormatException internal constructor(message: String) : IllegalArgumentException(message)

/** Bounded UTF-8 CSV. One physical line per record so preview errors always identify the input line. */
class DelimitedTable private constructor(
    val headers: List<String>,
    private val rows: List<Pair<Int, List<String>>>,
) {
    val size get() = rows.size

    /** Do not guess between multiple matching headers. Explicit templates match exact labels. */
    fun suggest(fields: List<TableField>, template: Map<String, String>? = null): Map<String, String> {
        val choices = mutableMapOf<String, String>()
        for (field in fields) {
            val match = if (template != null) template[field.id]?.takeIf { it in headers }
            else headers.singleOrNull { header ->
                header.equals(field.id, true) || header == field.title || header in field.aliases
            }
            if (match != null) choices[field.id] = match
        }
        return choices.filterValues { candidate -> choices.values.count { it == candidate } == 1 }
    }

    fun <T : Any> project(
        fields: List<TableField>, mapping: Map<String, String>,
        decode: (TableRow) -> T, validate: (List<T>) -> Unit = {},
    ): TablePreview<T> {
        require(fields.isNotEmpty() && fields.distinctBy { it.id }.size == fields.size)
        require(mapping.keys.all { id -> fields.any { it.id == id } } && headers.containsAll(mapping.values))
        require(mapping.values.distinct().size == mapping.size) { "同一列不能分配给多个字段" }
        val indexes = fields.associateWith { field ->
            require(!field.required || field.id in mapping) { "请选择“${field.title}”对应的列" }
            mapping[field.id]?.let(headers::indexOf)
        }
        val unique = linkedSetOf<T>()
        for ((number, cells) in rows) {
            try {
                val values = indexes.entries.associate { (field, index) ->
                    val text = index?.let(cells::get).orEmpty()
                    require(!field.required || text.isNotBlank()) { "请填写${field.title}" }
                    field.id to text
                }
                unique.add(decode(TableRow(values)))
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("第 $number 行，${e.message ?: "内容无效"}")
            }
        }
        val result = unique.toList()
        validate(result)
        return TablePreview(result, rows.size - result.size)
    }

    companion object {
        const val MAX_BYTES = 512 * 1024
        const val MAX_ROWS = 1024
        private const val MAX_COLUMNS = 32

        fun read(input: InputStream): DelimitedTable {
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = try {
                    input.read(buffer, 0, minOf(buffer.size, MAX_BYTES + 1 - bytes.size()))
                } catch (_: IllegalArgumentException) {
                    throw TableFormatException("文件读取失败，请重新选择")
                }
                if (count == -1) break
                if (count !in 1..MAX_BYTES - bytes.size()) throw TableFormatException("文件无法读取或超过 512 KiB")
                bytes.write(buffer, 0, count)
            }
            return try {
                parse(bytes.toByteArray())
            } catch (e: IllegalArgumentException) {
                throw TableFormatException(e.message ?: "请检查表格格式")
            }
        }

        private fun parse(bytes: ByteArray): DelimitedTable {
            val text = try {
                bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
            } catch (_: CharacterCodingException) {
                throw IllegalArgumentException("请将表格另存为 UTF-8 编码的 CSV 文件")
            }
            var headers: List<String>? = null
            val rows = mutableListOf<Pair<Int, List<String>>>()
            for ((index, line) in text.lineSequence().withIndex()) {
                if (line.isBlank()) continue
                val columns = split(line, index + 1, header = headers == null)
                val names = headers
                if (names == null) {
                    require(columns.none { it.isBlank() || it.length > 40 } && columns.distinct().size == columns.size) {
                        "首行列名须非空、各不相同，且每个不超过 40 个字符"
                    }
                    headers = columns
                } else {
                    require(rows.size < MAX_ROWS) { "最多导入 1024 行数据" }
                    require(columns.size == names.size) { "第 ${index + 1} 行的列数与表头不一致" }
                    rows += (index + 1) to columns
                }
            }
            require(headers != null && rows.isNotEmpty()) { "文件至少需要一行表头和一行数据" }
            return DelimitedTable(headers, rows)
        }

        private fun split(line: String, number: Int, header: Boolean): List<String> {
            val cells = mutableListOf<String>()
            var pos = 0
            do {
                require(cells.size < MAX_COLUMNS) { "每行最多 32 列" }
                val value = StringBuilder()
                var quoted = line.getOrNull(pos) == '"'
                if (quoted) pos++
                while (pos < line.length) {
                    val ch = line[pos++]
                    if (ch == '"') {
                        require(quoted) { "第 $number 行引号格式不正确" }
                        if (line.getOrNull(pos) == '"') pos++
                        else {
                            quoted = false
                            require(pos == line.length || line[pos] == ',') { "第 $number 行引号后应为逗号或行尾" }
                            break
                        }
                    } else if (!quoted && ch == ',') {
                        pos--
                        break
                    }
                    require(!ch.isISOControl() && Character.getType(line.codePointAt(pos - 1)) != Character.FORMAT.toInt() &&
                        ch != '\u2028' && ch != '\u2029') { "第 $number 行包含控制字符" }
                    require(value.length < 160) { "第 $number 行有单元格超过 160 个字符" }
                    value.append(ch)
                }
                require(!quoted) { "第 $number 行引号未闭合，不支持跨行单元格" }
                // API 8 labels reject ASCII padding but allow other spaces as significant characters.
                cells += if (header) value.toString().trim(' ') else value.toString().trim()
                pos++ // consume comma, including a trailing empty field
            } while (pos <= line.length)
            return cells
        }
    }
}
