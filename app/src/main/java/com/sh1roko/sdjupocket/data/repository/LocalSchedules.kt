package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleRuleCodec
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.features.schedule.ImportedLesson
import java.time.LocalDate
import java.time.LocalTime
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal data class LocalSchedules(
    val active: ScheduleOrigin = ScheduleOrigin.SCHOOL,
    val manual: LocalTimetable? = null,
    val ics: LocalTimetable? = null,
)

internal data class LocalTimetable(
    val semester: Semester,
    val lessons: List<ImportedLesson> = emptyList(),
    val rules: List<ScheduleRule> = emptyList(),
) {
    /** Rules are projected separately, including every lesson on a manual timetable. */
    fun index(): ScheduleIndex {
        val builder = ScheduleIndex.Builder(semester)
        for (lesson in lessons) with(lesson) {
            builder.add(date.toString(), semester.weekOf(date), name, place, start.toString(), end.toString())
        }
        return builder.build()
    }
}

/** One course_cache row per account and term. Older backup readers scan top-level arrays as JWGL days. */
internal object LocalSchedulesCodec {
    const val PREFIX = "local.v1:"
    private const val MAX_BYTES = 1024 * 1024
    private const val MAX_ITEMS = 4096

    fun key(term: AcademicTerm) = PREFIX + term.key

    fun encode(term: AcademicTerm, data: LocalSchedules): String = checked {
        data.validate(term)
        JSONObject().apply {
            put("term", term.key)
            put("active", data.active.name)
            data.manual?.let { put("manual", it.json()) }
            data.ics?.let { put("ics", it.json()) }
        }.toString().also(::checkSize)
    }

    fun decode(term: AcademicTerm, raw: String): LocalSchedules = checked {
        checkSize(raw)
        checkNesting(raw)
        val input = JSONTokener(raw)
        val root = JSONObject(input)
        require(input.nextClean() == '\u0000' && root.get("term") == term.key)
        require(root.keys().asSequence().all { it == "term" || it == "active" || it == "manual" || it == "ics" })
        LocalSchedules(
            active = ScheduleOrigin.valueOf(root.get("active") as String),
            manual = if (root.has("manual")) root.getJSONObject("manual").timetable() else null,
            ics = if (root.has("ics")) root.getJSONObject("ics").timetable() else null,
        ).also { it.validate(term) }
    }

    private fun LocalSchedules.validate(term: AcademicTerm) {
        require(AcademicTerm.parseKey(term.key) == term)
        require(active != ScheduleOrigin.MANUAL || manual != null)
        require(active != ScheduleOrigin.ICS || ics != null)
        manual?.let { require(it.lessons.isEmpty()) }
        ics?.let { require(it.lessons.isNotEmpty()) }
        for ((semester, lessons, rules) in listOfNotNull(manual, ics)) {
            require(term.containsStart(semester.firstMonday) && semester.teachingWeeks in 1..30)
            require(lessons.size <= MAX_ITEMS && rules.size <= MAX_ITEMS)
            val endExclusive = semester.firstMonday.plusWeeks(semester.teachingWeeks.toLong())
            for (lesson in lessons) with(lesson) {
                require(date >= semester.firstMonday && date < endExclusive)
                require(name.isNotBlank() && name.length <= 512 && place.length <= 512)
                require(start < end && start.second == 0 && end.second == 0 && start.nano == 0 && end.nano == 0)
            }
            val ids = hashSetOf<String>()
            for (rule in rules) {
                require(rule.term == semester.firstMonday.toString() && ids.add(rule.id))
                require(rule.weeks.all { it in 1..semester.teachingWeeks })
            }
        }
    }

    private fun LocalTimetable.json(): JSONObject {
        val rows = JSONArray()
        for (lesson in lessons) with(lesson) {
            rows.put(JSONArray().put(date.toString()).put(name).put(place).put(start.toString()).put(end.toString()))
        }
        val edits = JSONArray()
        var ruleBytes = 0
        for (rule in rules) {
            val encoded = Base64.getEncoder().encodeToString(ScheduleRuleCodec.encode(rule))
            ruleBytes += encoded.length
            require(ruleBytes <= MAX_BYTES)
            edits.put(encoded)
        }
        return JSONObject().put("firstMonday", semester.firstMonday.toString())
            .put("weeks", semester.teachingWeeks).put("lessons", rows).put("rules", edits)
    }

    private fun JSONObject.timetable(): LocalTimetable {
        require(length() == 4)
        val semester = Semester(LocalDate.parse(get("firstMonday") as String), get("weeks") as Int)
        val rows = getJSONArray("lessons")
        val edits = getJSONArray("rules")
        require(rows.length() <= MAX_ITEMS && edits.length() <= MAX_ITEMS)
        val lessons = List(rows.length()) { i ->
            val row = rows.getJSONArray(i)
            require(row.length() == 5)
            ImportedLesson(
                LocalDate.parse(row.get(0) as String), row.get(1) as String, row.get(2) as String,
                minute(row.get(3) as String), minute(row.get(4) as String),
            )
        }
        val rules = List(edits.length()) { i ->
            ScheduleRuleCodec.decode(Base64.getDecoder().decode(edits.get(i) as String))
        }
        return LocalTimetable(semester, lessons, rules)
    }

    private fun minute(value: String): LocalTime {
        require(value.length == 5)
        return LocalTime.parse(value)
    }

    private fun checkSize(value: String) {
        require(value.length <= MAX_BYTES && value.encodeToByteArray(throwOnInvalidSequence = true).size <= MAX_BYTES)
    }

    // Android's JSONTokener recursively parses arbitrary objects before we can check their fields.
    private fun checkNesting(raw: String) {
        var depth = 0
        var quoted = false
        var escaped = false
        for (c in raw) when {
            escaped -> escaped = false
            quoted && c == '\\' -> escaped = true
            c == '"' -> quoted = !quoted
            quoted -> continue
            c == '{' || c == '[' -> require(++depth <= 4)
            c == '}' || c == ']' -> require(--depth >= 0)
            else -> require(c != '\'' && c != '/' && c != '#' && c != '\u0000')
        }
        require(depth == 0 && !quoted)
    }

    // JSON, date and rule parsers may include private input in their exception messages.
    private inline fun <T> checked(block: () -> T): T = try {
        block()
    } catch (_: Exception) {
        throw IllegalArgumentException("本地课表数据无效或超过 1 MB")
    }
}
