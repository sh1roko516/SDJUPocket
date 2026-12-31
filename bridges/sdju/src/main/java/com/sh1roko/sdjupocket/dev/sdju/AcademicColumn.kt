package com.sh1roko.sdjupocket.dev.sdju

import com.sh1roko.sdjupocket.contracts.academic.ExamGroup
import com.sh1roko.sdjupocket.contracts.academic.Fields
import com.sh1roko.sdjupocket.contracts.academic.Grade
import com.sh1roko.sdjupocket.contracts.academic.GradeTerm
import com.sh1roko.sdjupocket.core.common.boundedJsonObject
import java.text.Normalizer
import org.json.JSONArray
import org.json.JSONObject

internal class AcademicRequest(params: Map<String, String>) {
    init {
        require(params.keys == setOf("column", "group", "offset", "refresh"))
    }

    val column = params.getValue("column").also { require(it == "grades" || it == "exams") }
    val group = params.getValue("group").index(48)
    val offset = params.getValue("offset").index(2000)
    val refresh = params.getValue("refresh").index(2) == 1

    private fun String.index(limit: Int): Int {
        val n = toIntOrNull()
        require(n != null && n in 0 until limit && n.toString() == this)
        return n
    }
}

private val spaces = Regex("""[\p{Cc}\p{Cf}\p{Cs}\p{Z}]+""")

private fun String.label(length: Int, optional: Boolean = false): String =
    replace(spaces, " ").trim().also { require(it.length <= length && (optional || it.isNotEmpty())) }

// A single precautions cell may hold several paragraphs. Keep every character while
// respecting the wire limit for one note and avoiding a split inside a surrogate pair.
private fun List<String>.notes(): JSONArray {
    val result = JSONArray()
    for (text in this) {
        var remaining = text.label(8 * 256)
        while (remaining.isNotEmpty()) {
            require(result.length() < 8)
            var length = minOf(remaining.length, 256)
            if (remaining[length - 1].isHighSurrogate()) length--
            require(length > 0)
            result.put(remaining.take(length).trimEnd())
            remaining = remaining.drop(length).trimStart()
        }
    }
    return result
}

// JWGL can add columns without changing the table selector. Match identity labels
// rather than bare "号" or every "姓名" so seat numbers and instructor names survive.
private val separators = Regex("""[^\p{L}\p{N}]+""")
private val identityHeader = Regex(
    """^姓名|学号|学籍号|考生号|准考证|身份证|证件|护照号|一卡通号|手机号|联系电话|电子邮箱""" +
        """|(?:学生|考生|学员|本人|用户)(?:姓名|名字|编号|代码|id|账号|邮箱|电话)""" +
        """|(?:student|candidate|user)(?:name|id|number|no|code)|idcard|passport|^name$|^id$""",
)

private fun String.identifiesStudent(): Boolean {
    val key = Normalizer.normalize(this, Normalizer.Form.NFKC).lowercase().replace(separators, "")
    return identityHeader.containsMatchIn(key)
}

private fun Fields.json(): JSONObject {
    val result = JSONObject()
    for ((key, value) in this) {
        if (key.identifiesStudent()) continue
        val name = key.label(64)
        require(result.length() < 32 && !result.has(name))
        result.put(name, value.label(512))
    }
    return result
}

/**
 * Store only the display projection, never the menu, raw HTML or student identifier.
 * The parallel arrays keep pagination independent of term-level GPA and status.
 */
internal class AcademicColumn private constructor(
    private val updatedAt: Long,
    private val groups: JSONArray,
    private val entries: JSONArray,
) {
    fun encode(): String = JSONObject().put("updatedAt", updatedAt)
        .put("groups", groups).put("entries", entries).toString()

    private fun previous(semester: String): GradeTerm? {
        for (i in 0 until groups.length()) {
            val group = groups.getJSONObject(i)
            if (group.getString("semester") != semester) continue
            val rows = entries.getJSONArray(i)
            val grades = List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                val fields = row.getJSONObject("fields")
                Grade(
                    row.getString("title"), row.getString("score"), row.opt("passed") as? Boolean,
                    row.getString("credits"), row.getString("points"),
                    fields.keys().asSequence().associateWith { fields.getString(it) },
                )
            }
            return GradeTerm(group.getString("name"), grades, semester)
        }
        return null
    }

    fun page(request: AcademicRequest, cached: Boolean, warning: String? = null): String {
        val group = request.group.takeIf { it < groups.length() } ?: 0
        val items = entries.optJSONArray(group) ?: JSONArray()
        val offset = request.offset.takeIf { group == request.group && it < items.length() } ?: 0
        val rows = JSONArray()
        val response = JSONObject().put("column", request.column).put("group", group).put("offset", offset)
            .put("updatedAt", updatedAt).put("cached", cached).put("groups", groups).put("rows", rows)
        if (warning != null) response.put("warning", warning)
        var available = MAX_PAGE - response.bytes()
        for (i in offset until minOf(items.length(), offset + 5)) {
            val row = items.getJSONObject(i)
            available -= row.bytes() + 1
            if (available < 0) break
            rows.put(row)
        }
        require(items.length() == 0 || rows.length() > 0)
        return response.toString()
    }

    companion object {
        // Reserve headroom for forwarding and optional feedback about a failed refresh.
        private const val MAX_PAGE = 12 * 1024 - 256
        private fun Any.bytes() = toString().encodeToByteArray().size

        fun decode(text: String): AcademicColumn {
            val json = boundedJsonObject(text, 8)
            val entries = json.getJSONArray("entries")
            // Apply the same boundary to snapshots written by earlier development builds.
            for (i in 0 until entries.length()) {
                val rows = entries.getJSONArray(i)
                for (j in 0 until rows.length()) {
                    val fields = rows.getJSONObject(j).getJSONObject("fields")
                    fields.keys().asSequence().filter { it.identifiesStudent() }.toList().forEach { fields.remove(it) }
                }
            }
            return AcademicColumn(json.getLong("updatedAt"), json.getJSONArray("groups"), entries)
        }

        private fun build(time: Long, columns: List<Pair<JSONObject, JSONArray>>): AcademicColumn {
            require(time > 0 && columns.size <= 48)
            val groups = JSONArray()
            val entries = JSONArray()
            var largest = 0
            for ((metadata, rows) in columns) {
                require(rows.length() <= 2000)
                groups.put(metadata.put("count", rows.length()))
                entries.put(rows)
                for (i in 0 until rows.length()) largest = maxOf(largest, rows.getJSONObject(i).bytes())
            }
            // Reject the whole replacement if even a single row would become unreachable.
            require(groups.bytes() + largest <= MAX_PAGE - 512)
            return AcademicColumn(time, groups, entries)
        }

        fun exams(time: Long, exams: List<ExamGroup>) = build(time, exams.map { group ->
            val metadata = JSONObject().put("name", if (group.finished) "已结束" else "未结束")
                .put("finished", group.finished)
            if (group.notes.isNotEmpty()) metadata.put("notes", group.notes.notes())
            val rows = JSONArray()
            for (exam in group.entries) {
                rows.put(JSONObject().put("title", exam.title.label(128))
                    .put("type", exam.type.label(128, true)).put("time", exam.time.label(128, true))
                    .put("place", exam.place.label(128, true)).put("fields", exam.fields.json()))
            }
            metadata to rows
        })

        fun grades(time: Long, terms: List<GradeTerm>, cached: AcademicColumn?) = build(time, terms.map { result ->
            val term = if (result.problem == null) result else result.keepingPrevious(cached?.previous(result.semester))
            val gpa = term.gpa
            val metadata = JSONObject().put("name", term.name.ifBlank { "学期 ${term.semester}" }.label(64))
                .put("semester", term.semester.label(64))
                .put("gpa", JSONObject().put("average", gpa.average?.toPlainString().orEmpty())
                    .put("credits", gpa.credits.toPlainString()).put("count", gpa.count))
            term.problem?.let { metadata.put("problem", it.label(256)) }
            val rows = JSONArray()
            for ((index, grade) in term.entries.withIndex()) {
                val row = JSONObject().put("title", grade.title.label(128))
                    .put("score", grade.score.label(64, true)).put("passed", grade.passed ?: JSONObject.NULL)
                    .put("credits", grade.credits.label(64, true)).put("points", grade.points.label(64, true))
                    .put("included", gpa.includes(index)).put("fields", grade.fields.json())
                gpa.convertedPoints(index)?.let { row.put("converted", it.toPlainString()) }
                rows.put(row)
            }
            metadata to rows
        })
    }
}
