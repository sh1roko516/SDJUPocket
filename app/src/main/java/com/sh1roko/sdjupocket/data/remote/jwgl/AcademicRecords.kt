package com.sh1roko.sdjupocket.data.remote.jwgl

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/** Keep identifiers, grades and course details out of generated toString() methods. */
internal class ExamGroup(val finished: Boolean, val entries: List<Exam>, val notes: List<String>)

/** Each status owns one expandable section, even when a page or old cache has multiple tables. */
internal fun List<ExamGroup>.byExamStatus(): List<ExamGroup> {
    if (size <= 1 || (size == 2 && !first().finished && last().finished)) return this
    return groupBy { it.finished }.map { (finished, groups) ->
        groups.singleOrNull() ?: ExamGroup(
            finished, groups.flatMap { it.entries }, groups.flatMap { it.notes }.distinct(),
        )
    }.sortedBy { it.finished }
}

internal class Exam(val title: String, val type: String, val time: String, val place: String, val fields: Fields)
internal class GradeTerm private constructor(
    val name: String,
    val entries: List<Grade>,
    val semester: String,
    val problem: String?,
    val gpa: TermGpa,
) {
    constructor(name: String, entries: List<Grade>, semester: String, problem: String? = null) :
        this(name, entries, semester, problem, TermGpa(entries))

    fun keepingPrevious(previous: GradeTerm?): GradeTerm {
        if (problem == null || previous == null || previous.semester != semester || previous.entries.isEmpty()) return this
        return GradeTerm(previous.name, previous.entries, semester, "本学期刷新失败，保留上次读取的成绩", previous.gpa)
    }
}
internal class Grade(
    val title: String,
    val score: String,
    val passed: Boolean?,
    val credits: String,
    val points: String,
    val fields: Fields,
)
internal typealias Fields = Map<String, String>

internal fun JSONObject.value(key: String): String =
    if (isNull(key)) "" else optString(key).trim().takeUnless { it == "null" }.orEmpty()

internal fun JSONObject.flag(key: String): Boolean? = when (value(key)) {
    "true", "1" -> true
    "false", "0" -> false
    else -> null
}

internal fun MutableMap<String, String>.field(label: String, value: String) {
    if (value.isNotBlank()) put(label, value)
}

internal fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

internal fun String.plainText(): String =
    if ('<' in this || '&' in this) Jsoup.parseBodyFragment(this).text() else this

internal fun Document.scripts() = select("script:not([src])").joinToString("\n") { it.data() }

internal fun String.jsValue(name: String): Any? {
    val start = Regex("""\b(?:var|let|const)\s+$name\s*=\s*""").find(this)?.range?.last ?: return null
    val rest = substring(start + 1)
    return if (rest.startsWith("JSON.parse(")) {
        val encoded = JSONTokener(rest.substringAfter('(')).nextValue() as String
        JSONTokener(encoded).nextValue()
    } else JSONTokener(rest).nextValue()
}

internal object AcademicRecords {
    private val noExam = Regex("暂无.*考试|没有.*考试|暂无数据|无考试|暂无安排")

    fun exams(doc: Document): List<ExamGroup> {
        val tables = doc.select("table.exam-table")
        if (tables.isEmpty()) {
            if (noExam.containsMatchIn(doc.body().text())) return emptyList()
            throw AcademicError("无法识别教务考试页面，请稍后刷新")
        }
        return tables.map { table ->
            val finished = table.closest(".finished") != null
            val notes = mutableListOf<String>()
            val entries = mutableListOf<Exam>()
            var headers: List<String>? = null
            for (row in table.select("tr")) {
                val cells = row.children().map { it.text().trim() }
                if (cells.all(String::isBlank)) continue
                if (row.selectFirst(".precautions-cell") != null || row.selectFirst("[colspan]") != null) {
                    val note = row.selectFirst(".precautions-cell")?.wholeText()?.lines()
                        ?.map(String::trim)?.filter(String::isNotEmpty)?.joinToString("\n")
                        ?: cells.filter(String::isNotBlank).joinToString("  ")
                    if (note.isNotBlank() && !noExam.containsMatchIn(note)) notes.add(note)
                    continue
                }
                if ("考试时间" in cells && "课程名称" in cells) {
                    headers = cells
                    continue
                }
                val labels = headers ?: throw AcademicError("未找到考试表头")
                if (labels.size != cells.size) throw AcademicError("考试表格列数已变化")
                val fields = labels.zip(cells).toMap().toMutableMap()
                fields.remove("序号")
                val name = fields.remove("课程名称").orEmpty()
                if (name.isBlank() && noExam.containsMatchIn(cells.joinToString())) continue
                entries += Exam(
                    name.ifBlank { "考试名称未公布" }, fields.remove("考试类型").orEmpty(),
                    fields.remove("考试时间").orEmpty(), fields.remove("考试地点").orEmpty(),
                    fields.filterValues { it.isNotBlank() },
                )
            }
            ExamGroup(finished, entries, notes.distinct())
        }.byExamStatus()
    }

    class Sheet(val student: String, val semesters: Map<String, String>)

    fun sheet(page: WebPage): Sheet {
        val doc = page.doc
        val script = doc.scripts()
        val student = page.url.pathSegments.last().takeIf { it.isId() }
            ?: Regex("""\bstudentId\s*=\s*['"]?(\d+)""").find(script)?.groupValues?.get(1)
            ?: throw AcademicError("教务成绩单缺少学生标识")
        val semesters = linkedMapOf<String, String>()
        doc.select("select#semester option").forEach { option ->
            val id = option.attr("value")
            if (id.isId()) semesters[id] = option.text().trim()
        }
        if (semesters.isEmpty()) {
            (script.jsValue("semesters") as? JSONArray)?.objects()?.forEach {
                val id = it.value("id")
                if (id.isId()) semesters[id] = it.value("nameZh")
            }
        }
        if (semesters.isEmpty() && doc.selectFirst("select#semester") == null) {
            throw AcademicError("未找到成绩单的学期列表")
        }
        return Sheet(student, semesters)
    }

    private fun String.isId() = isNotEmpty() && length <= 20 && all { it in '0'..'9' }

    fun grades(raw: String, semester: String, label: String, normalIds: Set<String>): GradeTerm {
        val json = JSONObject(raw)
        val groups = json.getJSONObject("semesterId2studentGrades")
        if (groups.length() > 0 && !groups.has(semester)) throw AcademicError("成绩单学期不匹配")
        val rows = if (groups.has(semester)) groups.getJSONArray(semester).objects() else emptyList()
        val visible = rows.filter { it.flag("published") == true }
        val name = visible.firstOrNull()?.value("semesterName").orEmpty()
            .ifBlank { json.optJSONObject("id2semesters")?.optJSONObject(semester)?.value("nameZh").orEmpty() }
            .ifBlank { label.ifBlank { "学期 $semester" } }
        return GradeTerm(name, visible.map { row ->
            val title = row.value("courseName").ifBlank { row.value("lessonName") }.ifBlank { "未命名课程" }
            val fields = buildMap {
                field("课程代码", row.value("courseCode"))
                field("英文名称", row.value("courseNameEn"))
                field("教学班", row.value("lessonName"))
                field("课程序号", row.value("lessonCode"))
                field("课程类别", row.value("courseType"))
                field("课程性质", row.value("courseProperty"))
                row.flag("compulsory")?.let { put("修读要求", if (it) "必修" else "选修") }
                if (normalIds.isNotEmpty() && row.value("id").isNotBlank() && row.value("id") !in normalIds) {
                    put("修读方式", "重修")
                }
                field("成绩说明", row.value("fillAGrace").plainText())
                field("成绩明细", row.value("gradeDetail").plainText())
                field("辅修课程", row.value("minorCourseName"))
                field("辅修代码", row.value("minorCourseCode"))
                field("辅修英文名", row.value("minorCourseNameEn"))
            }
            Grade(title, row.value("gaGrade"), row.flag("passed"), row.value("credits"), row.value("gp"), fields)
        }, semester)
    }
}
