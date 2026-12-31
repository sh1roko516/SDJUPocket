package com.sh1roko.sdjupocket.dev.sdju

import com.sh1roko.sdjupocket.contracts.academic.Exam
import com.sh1roko.sdjupocket.contracts.academic.ExamGroup
import com.sh1roko.sdjupocket.contracts.academic.Grade
import com.sh1roko.sdjupocket.contracts.academic.GradeTerm
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AcademicBridgeTest {
    @get:Rule val dir = TemporaryFolder()
    private val exams = mapOf("column" to "exams", "group" to "0", "offset" to "0", "refresh" to "0")
    private val grades = exams + ("column" to "grades")
    private var stamp = 1_812_345_000_000L
    private var offline = false
    private var expired = false
    private var failAutumn = false
    private var requests = 0
    private val cookie = """["JSESSIONID=sample-only; path=/; secure; httponly"]"""

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        requests++
        assertEquals("jwgl.sdju.edu.cn", request.url.host)
        if (offline) throw IOException("private response")
        val body = when (request.url.encodedPath) {
            "/home/menu" -> "[]"
            "/for-std/exam-arrange" -> """
                <table class="exam-table"><tr><th>课程名称</th><th>考试时间</th><th>座位号</th></tr>
                <tr><td>测试课程</td><td>09:00</td><td>3</td></tr>
                <tr><td class="precautions-cell" colspan="3">第一行
                第二行</td></tr></table>"""
            "/for-std/grade/sheet" -> """<script>var studentId = 42;</script>
                <select id="semester"><option value="5">春</option><option value="4">秋</option></select>"""
            "/for-std/grade/sheet/get-not-retake-grade/42" -> """{"notRetakeGradeIds":[]}"""
            "/for-std/grade/sheet/info/42" -> if (request.url.queryParameter("semester") == "5") {
                """{"semesterId2studentGrades":{"5":[
                {"published":true,"courseCode":"A","credits":2,"gaGrade":68},
                {"published":false,"courseName":"未公布课程"},
                {"published":true,"gaGrade":62},
                {"published":true,"gaGrade":62},
                {"published":true,"gaGrade":62},
                {"published":true,"gaGrade":62},
                {"published":true,"courseName":"跨页重修","courseCode":"A","credits":2,"gaGrade":96}
                ]}}"""
            } else if (failAutumn) throw IOException() else {
                """{"semesterId2studentGrades":{"4":[
                {"published":true,"courseName":"秋季课程","credits":3,"gaGrade":90,"gp":3.9,"passed":true}]}}"""
            }
            else -> error("Unexpected route")
        }
        val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("sample")
        if (expired) response.code(302).header("Location", "https://example.invalid/login")
        else response.code(200)
        response.body(body.toResponseBody()).build()
    }.build()
    private val bridge by lazy {
        AcademicBridge(dir.root, { client },
            seal = { text, owner -> "$owner:" + text.reversed() },
            open = { blob, owner -> require(blob.startsWith("$owner:")); blob.removePrefix("$owner:").reversed() },
            now = { stamp },
        )
    }

    private suspend fun read(
        params: Map<String, String> = exams, profile: String = "A", session: String = "one",
        local: Boolean = false,
    ) = JSONObject(bridge.query(profile, session, params, local) { it() })

    @Test fun onlyValidRequestsWithAnActiveWebLoginCanFetch() = runBlocking {
        assertThrows(LoginRequired::class.java) { runBlocking { read() } }
        bridge.remember("A", "one", cookie)
        val invalid = listOf("url" to "extra", "column" to "plan", "refresh" to "yes",
            "offset" to "01", "offset" to "-1", "group" to "48")
        for (pair in invalid) assertThrows(IllegalArgumentException::class.java) {
            runBlocking { read(exams + pair) }
        }
        assertThrows(IOException::class.java) { runBlocking { read(local = true) } }
        assertThrows(LoginRequired::class.java) { runBlocking { read(profile = "B") } }
        assertEquals(0, requests)
        assertFalse(File(dir.root, "jwgl-web-one").readText().contains("sample-only"))
        val first = read()
        assertFalse(first.getBoolean("cached"))
        val metadata = first.getJSONArray("groups").getJSONObject(0)
        assertFalse(metadata.getBoolean("finished"))
        assertEquals("第一行 第二行", metadata.getJSONArray("notes").getString(0))
        assertEquals("3", first.getJSONArray("rows").getJSONObject(0).getJSONObject("fields").getString("座位号"))
        val archive = File(dir.root, "A/exams.academic")
        assertFalse(archive.readText().contains("测试课程"))
        archive.copyTo(File(dir.root, "B/exams.academic"))
        assertThrows(IOException::class.java) { runBlocking { read(profile = "B", local = true) } }
        bridge.forget("one")
        assertFalse(File(dir.root, "jwgl-web-one").exists())
        stamp += 20_000
        assertEquals(first.getLong("updatedAt"), read(session = "two", local = true).getLong("updatedAt"))
        assertEquals(2, requests)
    }

    @Test fun wholeTermGpaSurvivesPagingAndPartialRefreshKeepsOnlyMatchingSemester() = runBlocking {
        bridge.remember("A", "one", cookie)
        val first = read(grades)
        assertEquals(5, first.getJSONArray("rows").length())
        assertFalse(first.getJSONArray("rows").getJSONObject(0).getBoolean("included"))
        val meta = first.getJSONArray("groups").getJSONObject(0)
        assertEquals(6, meta.getInt("count"))
        assertEquals("4.50", meta.getJSONObject("gpa").getString("average"))
        assertEquals(1, meta.getJSONObject("gpa").getInt("count"))
        val last = read(grades + ("offset" to "5")).getJSONArray("rows").getJSONObject(0)
        assertEquals("跨页重修", last.getString("title"))
        assertTrue(last.isNull("passed"))
        assertEquals("4.5", last.getString("converted"))
        failAutumn = true
        val autumn = read(grades + mapOf("refresh" to "1", "group" to "1", "offset" to "8"))
        assertEquals(0, autumn.getInt("offset"))
        assertTrue(autumn.getJSONArray("groups").getJSONObject(1).has("problem"))
        assertEquals("秋季课程", autumn.getJSONArray("rows").getJSONObject(0).getString("title"))
        assertTrue(autumn.getJSONArray("rows").getJSONObject(0).getBoolean("passed"))
        val fallback = read(grades + mapOf("group" to "6", "offset" to "1"), local = true)
        assertEquals(0, fallback.getInt("group"))
        assertEquals(0, fallback.getInt("offset"))
    }

    @Test fun expiredAndOfflineRefreshLeaveThePreviousSnapshotAlone() = runBlocking {
        bridge.remember("A", "one", cookie)
        expired = true
        assertThrows(LoginRequired::class.java) { runBlocking { read() } }
        assertEquals(1, requests)
        expired = false
        bridge.query("A", "one", exams, false) { /* preview */ }
        assertThrows(IOException::class.java) { runBlocking { read(local = true) } }
        val first = read()
        stamp += 60_000
        offline = true
        val stale = read(exams + ("refresh" to "1"))
        assertTrue(stale.getBoolean("cached"))
        assertFalse(stale.getString("warning").contains("private"))
        assertEquals(first.getLong("updatedAt"), stale.getLong("updatedAt"))
        offline = false
        expired = true
        assertTrue(read(exams + ("refresh" to "1")).getString("warning").contains("重新连接"))
        assertFalse(read(local = true).has("warning"))
    }

    @Test fun identityColumnsStayOutOfThePluginAndCacheWhileCourseDetailsRemain() {
        val visible = mapOf("座位号" to "3", "课程代码" to "A", "授课教师姓名" to "示例教师")
        val hidden = listOf("姓 名", "学生姓名", "学号", "证件号码", "身份证号", "考生号", "Student_ID")
        val fields = visible + hidden.associateWith { "private-marker" }
        val exam = Exam("考试", "", "", "", fields)
        val grade = Grade("课程", "90", true, "3", "3.9", fields)
        for ((request, column) in listOf(
            exams to AcademicColumn.exams(stamp, listOf(ExamGroup(false, listOf(exam), emptyList()))),
            grades to AcademicColumn.grades(stamp, listOf(GradeTerm("春", listOf(grade), "5")), null),
        )) {
            assertFalse(column.encode().contains("private-marker"))
            val earlier = JSONObject(column.encode())
            earlier.getJSONArray("entries").getJSONArray(0).getJSONObject(0).getJSONObject("fields")
                .put("准考证号", "private-marker")
            for (data in listOf(column, AcademicColumn.decode(earlier.toString()))) {
                val page = JSONObject(data.page(AcademicRequest(request), true))
                val result = page.getJSONArray("rows").getJSONObject(0).getJSONObject("fields")
                assertEquals(visible.size, result.length())
                visible.forEach { (key, value) -> assertEquals(value, result.getString(key)) }
            }
        }
    }

    @Test fun byteBudgetReducesThePageWithoutDroppingExtraFields() {
        val fields = (1..4).associate { "列$it" to "文".repeat(500) }
        val row = Exam("考试", "", "", "", fields)
        val column = AcademicColumn.exams(stamp, listOf(ExamGroup(false, List(5) { row }, emptyList())))
        val page = column.page(AcademicRequest(exams), false)
        assertTrue(page.encodeToByteArray().size < 12 * 1024)
        val items = JSONObject(page).getJSONArray("rows")
        assertEquals(1, items.length())
        assertEquals(4, items.getJSONObject(0).getJSONObject("fields").length())
    }

    @Test fun webCookiesRoundTripWithoutAllowingOtherOriginsOrPaths() {
        val web = JwglAcademicWeb(client)
        val school = "https://jwgl.sdju.edu.cn/home/menu".toHttpUrl()
        val cookie = Cookie.parse(school, "session=fake; Path=/home; Secure; HttpOnly")!!
        web.saveFromResponse(school, listOf(cookie))
        val restored = JwglAcademicWeb(client)
        restored.restore(web.snapshot())
        assertEquals(listOf(cookie), restored.loadForRequest(school))
        assertTrue(restored.loadForRequest("https://authserver.sdju.edu.cn/home/menu".toHttpUrl()).isEmpty())
        assertTrue(restored.loadForRequest("https://jwgl.sdju.edu.cn/login".toHttpUrl()).isEmpty())
        for (path in listOf("/for-std/%2Fadmin", "/for-std/../home", "//example.invalid/for-std/a")) {
            assertThrows(IOException::class.java) { runBlocking { restored.read(path) } }
        }
        assertEquals(0, requests)
    }
}
