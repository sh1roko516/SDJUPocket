package com.sh1roko.sdjupocket.data.remote.jwgl

import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import org.json.JSONObject

/**
 * 解析 jwgl getSchedules 响应：顶层是 {"yyyy-MM-dd": [item, ...]}。
 * item 里 type=1 才是课程（type=0 是日期占位/假期），context/startTime 可能为 null。
 */
object ScheduleParser {

    fun parse(raw: String): ScheduleIndex {
        if (raw.isBlank()) return ScheduleIndex.Empty
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return ScheduleIndex.Empty
        val result = ScheduleIndex.Builder()
        val dateKeys = root.keys()
        while (dateKeys.hasNext()) {
            val date = dateKeys.next()
            val dayItems = root.optJSONArray(date) ?: continue
            for (i in 0 until dayItems.length()) {
                val item = dayItems.optJSONObject(i) ?: continue
                result.addItem(date, item)
            }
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
