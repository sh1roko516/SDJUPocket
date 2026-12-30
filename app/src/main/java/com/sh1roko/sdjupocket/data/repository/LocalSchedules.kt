package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.core.common.boundedJsonObject
import com.sh1roko.sdjupocket.platform.runtime.validTableField
import com.sh1roko.sdjupocket.data.model.SchedulePayload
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

internal data class LocalSchedules(
    val active: ScheduleOrigin = ScheduleOrigin.SCHOOL,
    val manual: LocalTimetable? = null,
    val ics: LocalTimetable? = null,
    val overlays: List<ScheduleOrigin> = emptyList(),
    val table: LocalTimetable? = null,
) {
    val order get() = listOf(active) + overlays
    val tables get() = listOfNotNull(manual, ics, table)
}

internal data class LocalTimetable(
    val semester: Semester,
    val lessons: List<ImportedLesson> = emptyList(),
    val rules: List<ScheduleRule> = emptyList(),
) {
    /** Rules are projected separately, including every lesson on a manual timetable. */
    fun index(calendar: SchoolCalendar = SchoolCalendar.Legacy): ScheduleIndex {
        val builder = ScheduleIndex.Builder(semester, calendar)
        for (lesson in lessons) with(lesson) {
            builder.add(date.toString(), semester.weekOf(date), name, place, start.toString(), end.toString())
        }
        return builder.build()
    }
}

/** One course_cache row per account and term. Older backup readers scan top-level arrays as JWGL days. */
internal object LocalSchedulesCodec {
    const val PREFIX = "local.v1:"
    private const val MAX_ITEMS = 4096

    fun key(term: AcademicTerm) = PREFIX + term.key

    fun encode(term: AcademicTerm, data: LocalSchedules, calendar: SchoolCalendar = SchoolCalendar.Legacy): String = checked {
        data.validate(term, calendar)
        JSONObject().apply {
            put("term", term.key)
            put("active", data.active.name)
            if (data.overlays.isNotEmpty()) put("overlays", data.overlays.joinToString(",") { it.name })
            data.manual?.let { put("manual", it.json(calendar)) }
            data.ics?.let { put("ics", it.json(calendar)) }
            data.table?.let { put("table", it.json(calendar)) }
        }.toString().also(SchedulePayload::checkSize)
    }

    fun decode(term: AcademicTerm, raw: String, calendar: SchoolCalendar = SchoolCalendar.Legacy): LocalSchedules = checked {
        SchedulePayload.checkSize(raw)
        val root = boundedJsonObject(raw, maxDepth = 4)
        require(root.get("term") == term.key)
        val fields = setOf("term", "active", "manual", "ics", "overlays", "table")
        require(root.keys().asSequence().all { it in fields })
        LocalSchedules(
            active = ScheduleOrigin.valueOf(root.get("active") as String),
            overlays = if (root.has("overlays")) {
                val keys = root.get("overlays") as String
                require(keys.length in 1..64)
                keys.split(',').map(ScheduleOrigin::valueOf)
            } else emptyList(),
            manual = if (root.has("manual")) root.getJSONObject("manual").timetable(calendar) else null,
            ics = if (root.has("ics")) root.getJSONObject("ics").timetable(calendar) else null,
            table = if (root.has("table")) root.getJSONObject("table").timetable(calendar) else null,
        ).also { it.validate(term, calendar) }
    }

    private fun LocalSchedules.validate(term: AcademicTerm, calendar: SchoolCalendar) {
        require(calendar.parseKey(term.key) == term)
        require(order.distinct().size == order.size)
        require(ScheduleOrigin.MANUAL !in order || manual != null)
        require(ScheduleOrigin.ICS !in order || ics != null)
        require(ScheduleOrigin.TABLE !in order || table != null)
        manual?.let { require(it.lessons.isEmpty()) }
        ics?.let { require(it.lessons.isNotEmpty()) }
        table?.let {
            require(it.lessons.size in 1..1024 && it.lessons.toSet().size == it.lessons.size)
            require(it.lessons.all { row -> row.name.validTableField() && row.place.validTableField() })
        }
        for ((semester, lessons, rules) in tables) {
            require(calendar.containsStart(term, semester.firstMonday) && semester.teachingWeeks in 1..30)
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

    private fun LocalTimetable.json(calendar: SchoolCalendar): JSONObject {
        val rows = JSONArray()
        for (lesson in lessons) with(lesson) {
            rows.put(JSONArray().put(date.toString()).put(name).put(place).put(start.toString()).put(end.toString()))
        }
        val edits = JSONArray()
        var ruleBytes = 0
        for (rule in rules) {
            val encoded = Base64.getEncoder().encodeToString(ScheduleRuleCodec.encode(rule, calendar.slots.size))
            ruleBytes += encoded.length
            require(ruleBytes <= SchedulePayload.MAX_BYTES)
            edits.put(encoded)
        }
        return JSONObject().put("firstMonday", semester.firstMonday.toString())
            .put("weeks", semester.teachingWeeks).put("lessons", rows).put("rules", edits)
    }

    private fun JSONObject.timetable(calendar: SchoolCalendar): LocalTimetable {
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
            ScheduleRuleCodec.decode(Base64.getDecoder().decode(edits.get(i) as String), calendar.slots.size)
        }
        return LocalTimetable(semester, lessons, rules)
    }

    private fun minute(value: String): LocalTime {
        require(value.length == 5)
        return LocalTime.parse(value)
    }

    // JSON, date and rule parsers may include private input in their exception messages.
    private inline fun <T> checked(block: () -> T): T = try {
        block()
    } catch (_: Exception) {
        throw IllegalArgumentException("本地课表数据无效或超过 1 MB")
    }
}
