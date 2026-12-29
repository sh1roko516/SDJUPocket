package com.sh1roko.sdjupocket.data.remote.seat

import java.time.LocalDate
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SeatClientTest {
    @Test fun readSessionNeverAcceptsAFormOrLoginPath() {
        for (query in listOf("Space/map", "Space/seat", "space/pick", "seminar/seminar", "index/subscribe")) {
            SeatAccess.checkRead(query)
        }
        for (tab in listOf(SeatTab.History, SeatTab.Breaches)) {
            for (room in listOf(true, false)) SeatAccess.checkRead(SeatQuery(tab, room = room).recordPath)
        }
        for (path in listOf("login/user", "space/apply", "member/seat?query=1", "member/seat/../other")) {
            assertThrows(SeatError::class.java) { SeatAccess.checkRead(path) }
        }
    }

    @Test fun browserCanOnlyOpenTheKnownFormTargets() {
        for (tab in SeatTab.entries) for (room in listOf(true, false)) {
            assertTrue(SeatAccess.acceptsForm(SeatQuery(tab, room = room).schoolRoute))
        }
        val selection = Selection(Place("A1", "阅览室", "", ""), LocalDate.of(2026, 12, 21), false)
        val route = selection.route(Spot("a", "001", true))
        assertTrue(SeatAccess.acceptsForm(route))
        assertTrue(SeatAccess.acceptsForm(selection.copy(room = true).route()))
        for (bad in listOf("profile", "$route&seat_id=x", "$route#", route.replace("A1", "A%2F1"))) {
            assertFalse(SeatAccess.acceptsForm(bad))
        }
    }

    @Test fun requireOneSchoolAuthorizationAndMatchingMember() {
        val base = SeatClient.HOME + "#/cas?"
        assertEquals("example", SeatAccess.authorization((base + "cas=example").toHttpUrl()))
        for (query in listOf("", "cas=", "cas=null", "cas=x&cas=y")) {
            assertThrows(SeatError::class.java) { SeatAccess.authorization((base + query).toHttpUrl()) }
        }
        fun reply(token: Any, code: Int = 0) = JSONObject().put("code", code).put(
            "data", JSONObject().put("member", JSONObject().put("id", "sample").put("token", token)),
        )
        assertEquals("ok", SeatAccess.verifiedToken(reply("ok"), "sample"))
        for (bad in listOf(JSONObject.NULL, "null", "", "x\ny", JSONObject(), 1)) {
            assertThrows(SeatError::class.java) { SeatAccess.verifiedToken(reply(bad), "sample") }
        }
        assertThrows(SeatError::class.java) { SeatAccess.verifiedToken(reply("ok"), "other") }
        assertThrows(SeatError::class.java) { SeatAccess.verifiedToken(reply("ok", 401), "sample") }
        assertThrows(SeatError::class.java) { SeatAccess.decode("""{"code":401,"code":0}""") }
        assertThrows(SeatError::class.java) { SeatAccess.decode("""{"a":""" + "[".repeat(30) + "]".repeat(30) + "}") }
    }

    @Test fun restrictLoginRedirects() {
        assertTrue(SeatClient.trusted(SeatClient.HOME.toHttpUrl()))
        for (url in listOf("http://zwyy.sdju.edu.cn", "https://zwyy.sdju.edu.cn:444", "https://zwyy.sdju.edu.cn.example.org")) {
            assertFalse(SeatClient.trusted(url.toHttpUrl()))
        }
    }
}
