package com.sh1roko.sdjupocket.data.remote.seat

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONObject

internal enum class SeatTab(val label: String) {
    Book("预约"), Current("我的预约"), History("预约记录"), Breaches("违约记录")
}

internal data class SeatQuery(
    val tab: SeatTab = SeatTab.Book,
    val room: Boolean = false,
    val day: LocalDate? = null,
    val building: String = "",
    val page: Int = 1,
    val recordKind: Int = 0,
) {
    val recordKinds get() = if (room) listOf("1" to "普通空间", "2" to "大型空间")
        else listOf("1" to "普通座位", "3" to "研习座位", "4" to "考研座位")

    val recordPath get() = when {
        room && tab == SeatTab.Breaches -> "seminar/reneges"
        room -> "seminar/books"
        tab == SeatTab.Breaches -> "member/seatRenege"
        else -> "member/seat"
    }

    val schoolRoute get() = when (tab) {
        SeatTab.Book -> if (room) "space" else "seat"
        SeatTab.Current -> "current"
        else -> if (room) "profile/area-record" else "profile/seat-record"
    }
}

internal data class Place(val id: String, val name: String, val detail: String, val building: String)
internal data class Entry(val title: String, val time: String, val status: String)
internal data class SeatPage(
    val days: List<LocalDate> = emptyList(),
    val day: LocalDate? = null,
    val places: List<Place> = emptyList(),
    val records: List<Entry> = emptyList(),
    val pages: Int = 1,
    val buildings: List<Pair<String, String>> = emptyList(),
    val building: String = "",
)

internal data class Selection(val place: Place, val day: LocalDate, val room: Boolean) {
    fun route(seat: Spot? = null): String {
        val page = if (room) "space/apply" else "seat/appointment"
        val choice = if (seat != null && seat.available && !room) "&seat_id=" + seat.id else ""
        return page + "?id=" + place.id + "&date=" + day + choice
    }
}

internal data class Spot(val id: String, val name: String, val available: Boolean)
internal data class Period(val start: String, val end: String) {
    val label get() = "$start – $end"
}

internal data class Availability(
    val periods: List<Period> = emptyList(),
    val spots: List<Spot> = emptyList(),
    val notes: List<String> = emptyList(),
)

internal object SeatParser {
    private val idPattern = Regex("[0-9a-zA-Z_-]{1,64}")
    private val clock = Regex("""\b(?:[01]\d|2[0-3]):[0-5]\d""")
    private val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of("Asia/Shanghai"))
    private fun JSONObject.text(vararg keys: String) = keys.firstNotNullOfOrNull { key ->
        if (isNull(key)) null else optString(key).trim().takeIf { it.isNotEmpty() && it != "null" }
    }.orEmpty()
    private fun JSONObject.id() = text("id").takeIf(idPattern::matches)
        ?: throw SeatError("学校返回的场地编号无法识别")
    private fun JSONArray.rows() = List(length()) { getJSONObject(it) }

    fun dates(data: JSONArray) = List(data.length()) { LocalDate.parse(data.getString(it)) }.distinct().sorted()
    fun buildings(data: JSONArray) = data.rows().map { it.id() to it.text("name") }

    fun areas(data: JSONObject, days: List<LocalDate>, day: LocalDate): SeatPage {
        val areas = data.getJSONArray("area").rows().map {
            val location = listOf(it.text("premisesName"), it.text("storeyName")).filter(String::isNotEmpty).joinToString(" · ")
            val count = it.optInt("free_num", -1)
            val total = it.optInt("total_num", -1)
            val subtitle = if (count in 0..total && total > 0) "空闲 $count / $total" else "查看时段"
            Place(it.id(), it.text("name", "nameMerge"), subtitle, location)
        }.sortedWith(compareBy({ it.building }, { it.name }))
        return SeatPage(days, day, areas)
    }

    private fun capacity(room: JSONObject): String {
        val low = room.optInt("minPerson")
        val high = room.optInt("maxPerson")
        return when {
            low > 0 && high > low -> "$low–$high 人"
            high > 0 -> "最多 $high 人"
            else -> ""
        }
    }

    fun rooms(data: JSONObject, days: List<LocalDate>, day: LocalDate): SeatPage {
        val rooms = data.getJSONArray("data").rows().map {
            val location = listOf(it.text("top_name"), it.text("storey_name")).filter(String::isNotEmpty).joinToString(" · ")
            Place(it.id(), it.text("name", "nameMerge"), capacity(it), location)
        }
        return SeatPage(days, day, rooms, pages = data.optInt("last_page", 1).coerceAtLeast(1))
    }

    fun periods(map: JSONObject, day: LocalDate): List<Period> {
        val config = map.getJSONObject("date")
        if (config.optInt("reserveType") != 1) return emptyList()
        val entry = config.getJSONArray("list").rows().firstOrNull { it.text("day") == day.toString() }
        return entry?.optJSONArray("times")?.rows().orEmpty().filter { it.optInt("status") == 1 }.mapNotNull {
            val start = it.text("start")
            val end = it.text("end")
            if (clock.matches(start) && (clock.matches(end) || end == "24:00") && start < end) Period(start, end) else null
        }.distinct()
    }

    fun spots(data: JSONObject): List<Spot> {
        val rows = data.getJSONArray("list")
        val seats = HashMap<String, Spot>(rows.length())
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            val id = row.id()
            val name = row.text("name", "no")
            val previous = seats[id]
            // The same id is also the grid key and the booking target. Never offer conflicting rows.
            val available = name.isNotBlank() && row.optInt("status") == 1 &&
                (!row.has("in_label") || row.optString("in_label") == "1") &&
                (previous == null || (previous.available && previous.name == name))
            seats[id] = Spot(id, name, available)
        }
        return seats.values.sortedWith(compareBy(Spot::name, Spot::id))
    }

    // Room axis values are minutes from midnight. Some deployments also return HH:mm strings.
    private fun axisTime(raw: String): String? {
        val minutes = raw.toIntOrNull() ?: return clock.find(raw)?.value
        if (minutes !in 0..1440) return null
        return (minutes / 60).toString().padStart(2, '0') + ":" + (minutes % 60).toString().padStart(2, '0')
    }

    fun roomNotes(data: JSONObject, day: LocalDate): Availability {
        val detail = data.getJSONObject("detail")
        val info = data.getJSONObject("axis").getJSONArray("list").rows()
            .firstOrNull { it.text("date") == day.toString() }?.optJSONObject("info")
        return Availability(notes = buildList {
            capacity(detail).takeIf(String::isNotBlank)?.let { add("预约人数  $it") }
            val people = detail.optInt("signInPerson")
            if (people > 0) add("签到人数  $people 人")
            if (info == null) add("当日开放情况请查看学校预约页") else {
                val start = axisTime(info.text("start_time"))
                val end = axisTime(info.text("end_time"))
                if (start != null && end != null) add("开放时段  $start – $end")
                if (info.optInt("fully_booked") == 1) add("所选日期已约满")
                val minutes = info.optInt("min_time")
                val max = info.optInt("max_time")
                if (max > minutes && minutes > 0) add("预约时长  $minutes–$max 分钟")
                else if (minutes > 0) add("最短预约  $minutes 分钟")
            }
        })
    }

    private fun format(raw: String): String {
        val stamp = raw.toLongOrNull()
        return when (raw.length) {
            10, 13 -> if (stamp != null) formatter.format(Instant.ofEpochMilli(if (raw.length == 10) stamp * 1000 else stamp)) else raw
            else -> raw
        }
    }

    private fun entry(row: JSONObject, violation: Boolean): Entry {
        val location = row.text("nameMerge", "name_merge", "area_name", "areaName", "location")
        val name = row.text("name", "spacename", "space_name", "seat_name", "seatName", "no")
        val title = if (location.endsWith(name)) location else listOf(location, name).filter(String::isNotBlank).joinToString(" · ")
        val start = format(row.text("beginTime", "begin_time", "start_time", "startTime"))
        val end = format(row.text("endTime", "end_time", "finish_time", "finishTime"))
        val span = row.text("show_time", "showTime", "time").ifBlank {
            listOf(start, end).filter(String::isNotBlank).joinToString(" – ")
        }
        val time = if (violation) format(row.text("renegeTime", "renege_time")).ifBlank { span } else span
        val status = listOf(
            row.text("status_name", "statusName", "statusname", "renege_name", "reason"),
            row.text("seat_tips_zh", "seminar_tips_zh"),
        ).filter(String::isNotBlank).distinct().joinToString("\n")
        return Entry(title.ifBlank { "查看预约详情" }, time, status)
    }

    fun current(data: JSONArray) = SeatPage(records = data.rows().filter { it.optInt("type") in 1..4 }.map { entry(it, false) })

    fun records(data: JSONObject, query: SeatQuery) = SeatPage(
        records = data.getJSONArray("data").rows().map { entry(it, query.tab == SeatTab.Breaches) },
        pages = data.optInt("last_page", 1).coerceAtLeast(1),
    )
}
