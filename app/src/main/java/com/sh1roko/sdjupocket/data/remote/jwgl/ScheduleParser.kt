package com.sh1roko.sdjupocket.data.remote.jwgl

import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import org.json.JSONObject

/**
 * 解析 jwgl getSchedules 响应：顶层是 {"yyyy-MM-dd": [item, ...]}。
 * item 里 type=1 才是课程（type=0 是日期占位/假期），context/startTime 可能为 null。
 */
object ScheduleParser {

    fun parse(raw: String): List<ScheduleEntry> {
        if (raw.isBlank()) return emptyList()
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        val result = ArrayList<ScheduleEntry>()
        val dateKeys = root.keys()
        while (dateKeys.hasNext()) {
            val date = dateKeys.next()
            val dayItems = root.optJSONArray(date) ?: continue
            for (i in 0 until dayItems.length()) {
                val item = dayItems.optJSONObject(i) ?: continue
                val entry = toEntry(date, item) ?: continue
                result.add(entry)
            }
        }
        result.sortWith(compareBy({ it.date }, { it.slot }, { it.startTime }))
        return result
    }

    private fun toEntry(date: String, item: JSONObject): ScheduleEntry? {
        val name = item.optString("context").takeIf { it.isNotBlank() && it != "null" } ?: return null
        val startTime = item.optString("startTime").takeIf { it.isNotBlank() && it != "null" } ?: return null
        val endTime = item.optString("endTime").takeIf { it.isNotBlank() && it != "null" } ?: startTime
        val place = item.optString("place").let { if (it == "null") "" else it }
        val weekIndex = item.optInt("weekIndex", 0)
        return ScheduleEntry(
            date = date,
            name = name,
            place = place,
            startTime = startTime.take(5),
            endTime = endTime.take(5),
            weekIndex = weekIndex,
            slot = ScheduleEntry.slotOf(startTime),
            span = ScheduleEntry.spanOf(startTime, endTime),
        )
    }
}
