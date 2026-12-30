package com.sh1roko.sdjupocket.dev.sdju

import com.sh1roko.sdjupocket.data.model.CasException
import com.sh1roko.sdjupocket.data.model.ScheduleAuthExpiredException
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SdjuConnectionTest {
    @get:Rule val dir = TemporaryFolder()
    private val months = mutableListOf<YearMonth>()
    private val query = mapOf("week" to "1", "term" to "", "refresh" to "0")
    private var clock = 1_812_345_678_900L
    private var offGrid = false
    private var expired = false
    private var unavailable = false
    private val campus by lazy {
        SdjuConnection(
            dir.root,
            authenticate = { name, password ->
                if (password != "test") throw CasException("学号或密码错误")
                "sample-$name"
            },
            fetch = { token, month ->
                months.add(month)
                if (expired) throw ScheduleAuthExpiredException("expired")
                if (unavailable) throw java.io.IOException("unavailable")
                val dates = if (month.monthValue == 11) "2026-09-14" to "2026-09-27"
                    else "2027-02-22" to "2027-03-07"
                val name = if (offGrid) """ 测试\n\t课程  """ else "测试课程"
                val place = if (offGrid) """  A\n教室\t""" else "${token.last()}教室"
                val start = if (offGrid) "14:25" else "14:20:00"
                """{"${dates.first}":[{"context":"$name","place":"$place","type":1,
                    "weekIndex":1,"startTime":"$start","endTime":"15:50","extra":"private"}],
                    "${dates.second}":[{"type":0,"weekIndex":2}]}"""
            },
            // Stub the device cipher so tests can verify account / session binding on the JVM.
            seal = { value, owner -> "$owner:" + value.reversed() },
            open = { blob, owner -> require(blob.startsWith("$owner:")); blob.removePrefix("$owner:").reversed() },
            now = { clock },
            today = { LocalDate.of(2026, 10, 10) },
        )
    }
    private suspend fun read(
        params: Map<String, String> = query, account: String = "profile-A", session: String = "one",
    ) = JSONObject(campus.week(account, session, params) { write -> write() })

    @Test fun readsOneProjectedWeekAndReusesOfflineSemesterWithoutForwardingCredentials() = runBlocking {
        campus.login("A", "test")("profile-A", "one")
        val first = read()
        assertEquals("2026-2027学年第1学期", first.getString("term"))
        assertEquals("2026-09-14", first.getString("start"))
        assertEquals("[[1,0,0,0,0,0,0],[0,0,0,0,0,0,0]]", first.getJSONArray("counts").toString())
        val lesson = first.getJSONArray("lessons").getJSONObject(0)
        assertEquals("A教室", lesson.getString("place"))
        assertFalse(lesson.has("startTime"))
        assertFalse(lesson.has("endTime"))
        assertEquals(4, lesson.getInt("slot"))
        assertEquals(1, lesson.getInt("span"))
        assertFalse(first.toString().contains("sample-A"))
        assertFalse(first.toString().contains("private"))
        val term = File(dir.root, "profile-A/2026-2027-1.term")
        assertFalse(term.readText().contains("测试课程"))
        unavailable = true
        val emptyWeek = read(query + ("week" to "2"))
        assertEquals(0, emptyWeek.getJSONArray("lessons").length())
        assertEquals("测试课程", emptyWeek.getJSONArray("catalog").getString(0))
        assertEquals(listOf(YearMonth.of(2026, 11)), months)
        assertThrows(java.io.IOException::class.java) {
            runBlocking { read(query + ("refresh" to "1")) }
        }
        assertEquals("2026-09-14", read().getString("start"))
    }

    @Test fun prefetchNeverFetchesOrPublishesAndCacheRetainsTheOriginalFetchTime() = runBlocking {
        suspend fun peek(params: Map<String, String> = query) = JSONObject(
            campus.week("profile-A", "one", params, cacheOnly = true) { error("Prefetch wrote a term") },
        )
        campus.login("A", "test")("profile-A", "one")
        assertThrows(java.io.IOException::class.java) { runBlocking { peek() } }
        assertTrue(months.isEmpty())
        val first = read().getLong("updatedAt")
        assertEquals(clock, first)
        clock += 120_000
        assertEquals(first, peek(query + ("week" to "2")).getLong("updatedAt"))
        assertThrows(java.io.IOException::class.java) { runBlocking { peek(query + ("refresh" to "1")) } }
        assertEquals(1, months.size)
        assertEquals(clock, read(query + ("refresh" to "1")).getLong("updatedAt"))
        assertEquals(clock, peek().getLong("updatedAt"))
        val archive = File(dir.root, "profile-A/2026-2027-1.term")
        val envelope = archive.readText()
        archive.writeText(envelope.removeSuffix("$clock\n".reversed()))
        assertFalse(peek().has("updatedAt"))
        archive.writeText("damaged")
        assertThrows(java.io.IOException::class.java) { runBlocking { peek() } }
        assertEquals(2, months.size)
    }

    @Test fun nonstandardStartAndDisplayLabelsSurviveAnOfflineRoundTrip() = runBlocking {
        offGrid = true
        campus.login("A", "test")("profile-A", "one")
        repeat(2) {
            val week = read()
            val lesson = week.getJSONArray("lessons").getJSONObject(0)
            assertEquals("14:25", lesson.getString("startTime"))
            assertEquals("15:50", lesson.getString("endTime"))
            assertEquals("测试 课程", lesson.getString("context"))
            assertEquals("A 教室", lesson.getString("place"))
            assertEquals("测试 课程", week.getJSONArray("catalog").getString(0))
            unavailable = true
        }
    }

    @Test fun changesSemesterAndRejectsInjectedParametersBeforeMakingRequests() = runBlocking {
        campus.login("A", "test")("profile-A", "one")
        for (invalid in listOf(query + ("url" to "extra"), query + ("term" to "2025"), query + ("week" to "0"))) {
            assertThrows(Exception::class.java) { runBlocking { read(invalid) } }
        }
        assertTrue(months.isEmpty())
        val second = read(query + ("term" to "2026-2027学年第2学期"))
        assertEquals("2027-02-22", second.getString("start"))
        assertEquals(2, second.getJSONArray("terms").length())
        assertEquals("2026-09-14", read().getString("start"))
        assertEquals(listOf(YearMonth.of(2027, 5), YearMonth.of(2026, 11)), months)
    }

    @Test fun previewDoesNotCommitAndTokenExpiryDoesNotDeleteACachedTerm() = runBlocking {
        campus.login("A", "test")("profile-A", "one")
        campus.week("profile-A", "one", query) { /* no persistence */ }
        assertFalse(File(dir.root, "profile-A").exists())
        read()
        expired = true
        assertThrows(LoginRequired::class.java) { runBlocking { read(query + ("refresh" to "1")) } }
        campus.forgetLogin("one")
        assertFalse(File(dir.root, "jwgl-token-one").exists())
        assertEquals("2026-09-14", read().getString("start"))
        assertThrows(LoginRequired::class.java) { runBlocking { read(query + ("refresh" to "1")) } }
        Unit
    }

    @Test fun failedLoginCannotReplaceAnotherProfileOrReadAnUnrelatedSession() = runBlocking {
        campus.login("A", "test")("profile-A", "one")
        assertThrows(LoginProblem::class.java) { runBlocking { campus.login("B", "bad") } }
        assertThrows(LoginRequired::class.java) { runBlocking { read(account = "profile-B") } }
        assertTrue(months.isEmpty())
        campus.login("B", "test")("profile-B", "two")
        assertEquals("B教室", read(account = "profile-B", session = "two")
            .getJSONArray("lessons").getJSONObject(0).getString("place"))
        assertEquals("A教室", read().getJSONArray("lessons").getJSONObject(0).getString("place"))
    }
}
