package com.sh1roko.sdjupocket.data.remote.jwgl

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.JwglException
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.Semester
import java.time.LocalDate
import org.json.JSONObject

/** A response spans seven months. A week number alone cannot identify its semester. */
object ScheduleParser {
    private data class DatedItem(val firstMonday: LocalDate, val date: String, val item: JSONObject)

    fun parse(raw: String, term: AcademicTerm): ScheduleIndex {
        val root = JSONObject(raw)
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
            ?: throw JwglException("教务系统尚未返回该学期的教学日历")
        val result = ScheduleIndex.Builder(Semester(first.key, first.value.max()))
        for ((monday, date, item) in lessons) {
            if (monday == first.key) result.addItem(date, item)
        }
        return result.build()
    }

    private fun ScheduleIndex.Builder.addItem(date: String, item: JSONObject) {
        val name = item.optString("context").takeIf { it.isNotBlank() && it != "null" } ?: return
        val startTime = item.optString("startTime").takeIf { it.isNotBlank() && it != "null" } ?: return
        val endTime = item.optString("endTime").takeIf { it.isNotBlank() && it != "null" } ?: startTime
        val place = item.optString("place").let { if (it == "null") "" else it }
        val weekIndex = item.optInt("weekIndex", 0)
        add(date, weekIndex, name, place, startTime.take(5), endTime.take(5))
    }
}
