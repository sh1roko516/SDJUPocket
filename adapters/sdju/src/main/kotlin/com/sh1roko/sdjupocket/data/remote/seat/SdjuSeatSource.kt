package com.sh1roko.sdjupocket.data.remote.seat

import com.sh1roko.sdjupocket.contracts.seats.SeatSource
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

val SeatQuery.recordKinds get() = if (room) listOf("1" to "普通空间", "2" to "大型空间")
    else listOf("1" to "普通座位", "3" to "研习座位", "4" to "考研座位")

val SeatQuery.recordPath get() = when {
    room && tab == SeatTab.Breaches -> "seminar/reneges"
    room -> "seminar/books"
    tab == SeatTab.Breaches -> "member/seatRenege"
    else -> "member/seat"
}

val SeatQuery.schoolRoute get() = when (tab) {
    SeatTab.Book -> if (room) "space" else "seat"
    SeatTab.Current -> "current"
    else -> if (room) "profile/area-record" else "profile/seat-record"
}

fun Selection.route(seat: Spot? = null): String {
    val page = if (room) "space/apply" else "seat/appointment"
    val choice = if (seat != null && seat.available && !room) "&seat_id=" + seat.id else ""
    return page + "?id=" + place.id + "&date=" + day + choice
}

/** The authenticated transport is supplied once by the host. All read paths are fixed here. */
class SdjuSeatSource(private val read: suspend (String, JSONObject) -> Any) : SeatSource {
    override suspend fun current() = SeatParser.current(read("index/subscribe", JSONObject()) as JSONArray)

    override suspend fun records(query: SeatQuery): SeatPage {
        val type = query.recordKinds.getOrNull(query.recordKind)?.first ?: throw SeatError("请选择有效的记录分类")
        val input = JSONObject().put("type", type).put("page", query.page).put("limit", 10)
        return SeatParser.records(read(query.recordPath, input) as JSONObject, query)
    }

    override suspend fun days(room: Boolean, requested: LocalDate): List<LocalDate> {
        val dates = if (room) {
            read("seminar/siftdate", JSONObject()) as JSONArray
        } else {
            val top = read("space/pcTopFor", JSONObject().put("day", requested.toString())) as JSONObject
            top.getJSONArray("date")
        }
        return SeatParser.dates(dates)
    }

    override suspend fun buildings(day: LocalDate): List<Pair<String, String>> =
        SeatParser.buildings(read("seminar/index", JSONObject().put("day", day.toString())) as JSONArray)

    override suspend fun rooms(day: LocalDate, building: String?, page: Int): SeatPage {
        val ids = JSONArray().apply { if (building != null) put(building) }
        val body = JSONObject().put("premises", ids).put("floor", JSONArray())
            .put("category", JSONArray()).put("boutique", JSONArray()).put("name", "")
            .put("room", "").put("members", "").put("date", day.toString()).put("page", page)
        return SeatParser.rooms(read("seminar/list", body) as JSONObject, listOf(day), day)
    }

    override suspend fun areas(day: LocalDate): SeatPage {
        val body = JSONObject().put("premisesIds", JSONArray()).put("categoryIds", JSONArray())
            .put("storeyIds", JSONArray()).put("boutiqueIds", JSONArray()).put("date", day.toString())
        return SeatParser.areas(read("space/pick", body) as JSONObject, listOf(day), day)
    }

    override suspend fun roomDetails(selection: Selection): Availability {
        val input = JSONObject().put("id", selection.place.id).put("day", selection.day.toString())
        return SeatParser.roomNotes(read("seminar/seminar", input) as JSONObject, selection.day)
    }

    override suspend fun periods(selection: Selection): List<Period> {
        val input = JSONObject().put("id", selection.place.id)
        return SeatParser.periods(read("Space/map", input) as JSONObject, selection.day)
    }

    override suspend fun spots(selection: Selection, period: Period): List<Spot> {
        val input = JSONObject().put("id", selection.place.id).put("day", selection.day.toString())
            .put("start_time", period.start).put("end_time", period.end)
            .put("label_id", "").put("begdate", "").put("enddate", "")
        return SeatParser.spots(read("Space/seat", input) as JSONObject)
    }
}
