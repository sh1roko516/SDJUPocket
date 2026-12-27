package com.sh1roko.sdjupocket.data.remote.jwgl

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.JwglException
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.Semester
import java.time.LocalDate
import org.json.JSONObject

/** A response spans seven months. A week number alone cannot identify its semester. */
object ScheduleParser {
    private val responses = ScheduleResponses(::parse)

    internal fun cachedIndex(accountId: Long, raw: String, term: AcademicTerm) =
        responses.read(accountId, term, raw)

    internal fun clearCachedIndexes() = responses.clear()

    private data class DatedItem(val firstMonday: LocalDate, val date: String, val item: JSONObject)

    fun parse(raw: String, term: AcademicTerm): ScheduleIndex = parse(JSONObject(raw), term)

    internal fun parse(root: JSONObject, term: AcademicTerm): ScheduleIndex {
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
        val index = result.build()
        if (index.size == 0 && lessons.any { it.firstMonday == first.key &&
                it.item.optString("context").let { name -> name.isNotBlank() && name != "null" } }) {
            throw JwglException("教务系统返回的课程时间无法识别")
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

/** Share only immutable parsed indexes. Each consumer reads its own source, verifies
 * ownership and freshness, and projects its current rules independently. */
internal class ScheduleResponses(private val parse: (String, AcademicTerm) -> ScheduleIndex) {
    private class Snapshot(val account: Long, val term: AcademicTerm, val payload: String, val index: Lazy<ScheduleIndex>)
    private var recent = emptyList<Snapshot>()

    fun read(account: Long, term: AcademicTerm, raw: String): ScheduleIndex {
        if (account < 0 || raw.length > MAX_CHARS) return parse(raw, term)
        // Compare the full payload. An import may replace a term at the same timestamp.
        val entry = synchronized(this) {
            recent.firstOrNull { it.account == account && it.term == term && it.payload == raw }
                ?: Snapshot(account, term, raw, lazy { parse(raw, term) }).also { next ->
                    // At a semester boundary the reminder service needs two adjacent terms.
                    recent = listOfNotNull(next, recent.firstOrNull { it.account == account && it.term != term })
                }
        }
        // Parsing (including a concurrent first read) never blocks logout or invalidation.
        return entry.index.value
    }

    @Synchronized fun clear() { recent = emptyList() }

    private companion object {
        const val MAX_CHARS = 512 * 1024
    }
}
