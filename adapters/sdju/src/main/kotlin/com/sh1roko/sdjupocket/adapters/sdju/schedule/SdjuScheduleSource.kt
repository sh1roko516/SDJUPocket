package com.sh1roko.sdjupocket.adapters.sdju.schedule

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.SchoolScheduleDocument
import com.sh1roko.sdjupocket.data.model.SchoolScheduleError
import com.sh1roko.sdjupocket.data.model.SchoolScheduleFormat
import com.sh1roko.sdjupocket.data.model.SchoolScheduleSource
import com.sh1roko.sdjupocket.data.model.Semester
import java.time.LocalDate
import java.time.YearMonth
import org.json.JSONObject

/** The authenticated host request accepts only a month. It never exposes tokens or an HTTP client. */
class SdjuScheduleSource(private val readMonth: suspend (YearMonth) -> String) : SchoolScheduleSource {
    override suspend fun fetch(term: AcademicTerm): SchoolScheduleDocument {
        // getSchedules returns a seven-month window straddling semester boundaries.
        val month = if (term.number == 1) YearMonth.of(term.startYear, 11) else YearMonth.of(term.startYear + 1, 5)
        val raw = readMonth(month)
        return SchoolScheduleDocument(term, raw, SdjuScheduleFormat.decode(term, raw))
    }
}

/** The same school layout is used by the network response, SQLite, legacy preferences and backups. */
object SdjuScheduleFormat : SchoolScheduleFormat {
    override fun decode(term: AcademicTerm, payload: String): ScheduleIndex = parse(JSONObject(payload), term)

    override fun acceptsBackup(term: AcademicTerm?, payload: String): Boolean {
        val json = JSONObject(payload)
        for (key in json.keys()) {
            val items = json.optJSONArray(key) ?: continue
            for (i in 0 until items.length()) {
                val week = items.optJSONObject(i)?.optInt("weekIndex", 0) ?: continue
                require(week in 0..60)
            }
        }
        if (term == null) return true
        return try {
            parse(json, term)
            true
        } catch (_: SchoolScheduleError) {
            false
        }
    }

    private data class DatedItem(val firstMonday: LocalDate, val date: String, val item: JSONObject)

    private fun parse(root: JSONObject, term: AcademicTerm): ScheduleIndex {
        val weeksByMonday = mutableMapOf<LocalDate, MutableSet<Int>>()
        val lessons = mutableListOf<DatedItem>()
        for (key in root.keys()) {
            val date = runCatching { LocalDate.parse(key) }.getOrNull() ?: continue
            val items = root.optJSONArray(key) ?: continue
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val week = item.optInt("weekIndex")
                if (week !in 1..60 || !item.optBoolean("teachingWeek", true)) continue
                val monday = Semester.startOf(date, week)
                if (!term.containsStart(monday)) continue
                // type=0 carries calendar metadata even on days without a class.
                weeksByMonday.getOrPut(monday) { mutableSetOf() }.add(week)
                if (item.optInt("type", 1) != 0) lessons.add(DatedItem(monday, key, item))
            }
        }
        val first = weeksByMonday.maxByOrNull { it.value.size }
            ?: throw SchoolScheduleError("教务系统尚未返回该学期的教学日历")
        val result = ScheduleIndex.Builder(Semester(first.key, first.value.max()))
        for ((monday, date, item) in lessons) {
            if (monday == first.key) result.addItem(date, item)
        }
        val index = result.build()
        if (index.size == 0 && lessons.any { it.firstMonday == first.key &&
                it.item.optString("context").let { name -> name.isNotBlank() && name != "null" } }) {
            throw SchoolScheduleError("教务系统返回的课程时间无法识别")
        }
        return index
    }

    private fun ScheduleIndex.Builder.addItem(date: String, item: JSONObject) {
        val name = item.optString("context").takeIf { it.isNotBlank() && it != "null" } ?: return
        val startTime = minute(item.optString("startTime")) ?: return
        val endTime = minute(item.optString("endTime"))?.takeIf { it >= startTime } ?: startTime
        val place = item.optString("place").let { if (it == "null") "" else it }
        val weekIndex = item.optInt("weekIndex", 0)
        add(date, weekIndex, name, place, startTime, endTime)
    }

    // 8:10 and 08:10:00 must match the same slot. Never feed invalid times to the
    // overview, widget or reminder clocks, even when opening an old cached response.
    private fun minute(value: String): String? {
        val time = value.trim()
        val colon = time.indexOf(':')
        if (colon !in 1..2 || time.length < colon + 3) return null
        if (time.length > colon + 3) {
            val end = colon + 6
            if (time.length < end || time[colon + 3] != ':' ||
                time[colon + 4] !in '0'..'5' || time[colon + 5] !in '0'..'9') return null
            if (time.length > end && (time[end] != '.' || time.length - end !in 2..10 ||
                    time.substring(end + 1).any { it !in '0'..'9' })) return null
        }
        val hour = time.substring(0, colon)
        if (hour.any { it !in '0'..'9' } || hour.toInt() > 23 ||
            time[colon + 1] !in '0'..'5' || time[colon + 2] !in '0'..'9') return null
        return time.take(colon + 3).padStart(5, '0')
    }
}
