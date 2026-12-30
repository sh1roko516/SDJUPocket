package com.sh1roko.sdjupocket.dev.learning

import com.sh1roko.sdjupocket.adapters.chaoxing.StudyEndpoint
import com.sh1roko.sdjupocket.adapters.chaoxing.StudyEndpoint.*
import com.sh1roko.sdjupocket.contracts.study.StudyPageChangedException
import com.sh1roko.sdjupocket.contracts.study.StudySignInRequired
import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import java.io.IOException
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LearningGatewayTest {
    private val cookies = listOf("sid=work-private", "sid=class-private", "sid=exam-private", "sid=mobile-private")
    private val courses = """{"channelList":[{"content":{"course":{"data":[{"id":42,"name":"数学"}]}}}]}"""
    private val homework = """<ul class="nav">
        <li data="/task?courseId=42&amp;workId=private-work-id" data-end-time="2025-01-02T12:00:00Z">
        <div role="option"><p>题一</p><span>待交</span><span>数…</span></div></li>
        <li><div role="option"><p>题二</p><span>未提交</span><span>物理</span>
        <span class="fr">还剩 30 分钟</span></div></li>
        <li><div role="option"><p>题三</p><span>已提交</span><span class="fr">还剩 3 小时</span></div></li></ul>"""
    private val mobile = """<ul class="ks_list"><li data="/test?moocId=42">
        <dl><dt>期末</dt><dd>09:00</dd></dl><span class="ks_state">未开始</span></li></ul>"""

    private fun Request.reply(text: String = "", code: Int = 200): Response = Response.Builder()
        .request(this).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
        .header("Date", "Wed, 01 Jan 2025 00:00:00 GMT")
        .header("Set-Cookie", "sid=replacement")
        .body(text.toResponseBody()).build()

    private fun Request.redirect(location: String): Response =
        reply(code = 302).newBuilder().header("Location", location).build()

    // Coroutine stack-trace recovery may chain a copy of the exception to its original.
    private fun assertSanitized(error: Throwable) {
        for (failure in generateSequence(error) { it.cause }) {
            assertEquals(error.javaClass, failure.javaClass)
            assertNull(failure.message)
        }
    }

    private fun Request.empty(endpoint: StudyEndpoint): Response = when (endpoint) {
        COURSES -> reply("""{"channelList":[]}""")
        HOMEWORK -> reply("暂无作业")
        EXAMS, MOBILE_EXAMS -> reply("暂无考试")
    }

    private fun gateway(respond: Request.(StudyEndpoint) -> Response) = LearningGateway(Interceptor { chain ->
        val request = chain.request()
        val endpoint = StudyEndpoint.entries.single {
            it.address.toHttpUrl().encodedPath == request.url.encodedPath
        }
        assertEquals("GET", request.method)
        assertEquals(endpoint.address.toHttpUrl().host, request.url.host)
        assertTrue(request.url.isHttps)
        assertEquals(443, request.url.port)
        assertEquals("", request.url.username)
        assertEquals(StudyEndpoint.PORTAL, request.header("Referer"))
        assertEquals(USER_AGENT, request.header("User-Agent"))
        assertNull(request.header("Authorization"))
        request.respond(endpoint)
    })

    @Test fun fixedSlotsServerClockAndMobileFallbackExposeOnlyNormalizedFields() = runBlocking {
        val calls = ConcurrentLinkedQueue<StudyEndpoint>()
        val source = gateway { endpoint ->
            calls += endpoint
            val slot = listOf(HOMEWORK, COURSES, EXAMS, MOBILE_EXAMS).indexOf(endpoint)
            assertEquals(cookies[slot], header("Cookie"))
            when (endpoint) {
                HOMEWORK -> if (url.query == null) redirect("?page=1#top") else reply(homework)
                COURSES -> reply(courses)
                EXAMS -> reply("<title>用户登录</title>")
                MOBILE_EXAMS -> reply(mobile)
            }
        }
        val data = source.fetch(cookies)
        assertEquals(5, calls.size)
        assertEquals(2, calls.count { it == HOMEWORK })
        val assignments = data.assignments.value!!
        assertEquals(2, assignments.size)
        assertEquals("42", assignments[0].courseId)
        assertEquals("数学", assignments[0].course)
        assertEquals(Instant.parse("2025-01-02T12:00:00Z"), assignments[0].deadline)
        assertFalse(assignments[0].approximateDeadline)
        assertNull(assignments[0].reminderId)
        assertNull(assignments[1].courseId)
        assertEquals(Instant.parse("2025-01-01T00:30:00Z"), assignments[1].deadline)
        assertTrue(assignments[1].approximateDeadline)
        val exam = data.exams.value!!.single()
        assertEquals("数学", exam.course)
        assertEquals("09:00", exam.time)
        assertEquals("未开始", exam.status)
        val encoded = data.encode()
        for (forbidden in listOf("private", "Cookie", "replacement", "/task", "page=1")) {
            assertFalse(forbidden in encoded)
        }
    }

    @Test fun failedNamesKeepIndependentAssignmentLabelsAndExplicitEmptyExams() = runBlocking {
        val data = gateway {
            when (it) {
                COURSES -> throw IOException("private")
                HOMEWORK -> reply(homework)
                EXAMS -> empty(it)
                MOBILE_EXAMS -> throw AssertionError("An explicit empty result must not trigger fallback")
            }
        }.fetch(cookies)
        assertEquals("unavailable", data.courses.status)
        assertNull(data.courses.value)
        assertEquals("数…", data.assignments.value!!.first().course)
        assertEquals(0, data.exams.value!!.size)
        assertFalse("private" in data.encode())
    }

    @Test fun malformedSectionsDoNotPublishFalseZeroOrFallbackAfterTransportFailure() = runBlocking {
        val data = gateway {
            when (it) {
                COURSES -> empty(it)
                HOMEWORK -> reply("新格式")
                EXAMS -> reply(code = 403)
                MOBILE_EXAMS -> throw AssertionError("A transport error cannot trigger fallback")
            }
        }.fetch(cookies)
        val summary = JSONObject(data.read("summary", 0))
        assertEquals(0, summary.getJSONObject("courses").getInt("count"))
        assertEquals("changed", summary.getJSONObject("assignments").getString("status"))
        assertSame(JSONObject.NULL, summary.getJSONObject("assignments").get("count"))
        assertEquals("unavailable", summary.getJSONObject("exams").getString("status"))
        assertSame(JSONObject.NULL, summary.getJSONObject("exams").get("count"))
    }

    @Test fun invalidSlotsOrExpiredSiblingNeverAuthorizeASnapshot() {
        val never = gateway { throw AssertionError("Invalid input reached transport") }
        for (invalid in listOf(cookies.dropLast(1), listOf("", "", "", ""), cookies.dropLast(1) + "x=1\r\ny=2")) {
            assertThrows(StudySignInRequired::class.java) { runBlocking { never.fetch(invalid) } }
        }
        val cases = listOf<Request.() -> Response>(
            { reply(code = 401) },
            { redirect("https://passport2.chaoxing.com/login") },
            { reply("<title>用户登录</title>") },
            { reply("""{"msg":"请重新登录"}""") },
        )
        for (expired in cases) {
            val source = gateway { if (it == COURSES) expired() else empty(it) }
            val error = assertThrows(StudySignInRequired::class.java) { runBlocking { source.fetch(cookies) } }
            assertSanitized(error)
        }
    }

    @Test fun allFailedSectionsNeverCreateOrReplaceACache() {
        val unavailable = gateway { throw SecurityException("private") }
        val failure = assertThrows(IOException::class.java) { runBlocking { unavailable.fetch(cookies) } }
        assertEquals(IOException::class.java, failure.javaClass)
        assertSanitized(failure)
        val changed = gateway { reply("unrecognized") }
        assertThrows(StudyPageChangedException::class.java) { runBlocking { changed.fetch(cookies) } }
    }

    @Test fun redirectsCannotChangeCookieOriginOrPathAndStopAfterFiveReads() = runBlocking {
        for (target in listOf(
            "/work/other", "https://mooc1.chaoxing.com/work/stu-work", "http://mooc1-api.chaoxing.com/work/stu-work",
            "https://user@mooc1-api.chaoxing.com/work/stu-work", "https://mooc1-api.chaoxing.com:8443/work/stu-work",
            "?loop=1",
        )) {
            val calls = AtomicInteger()
            val data = gateway {
                if (it != HOMEWORK) empty(it) else {
                    calls.incrementAndGet()
                    redirect(target)
                }
            }.fetch(cookies)
            assertEquals("changed", data.assignments.status)
            assertEquals(if (target == "?loop=1") 5 else 1, calls.get())
        }
    }

    @Test fun rejectsOverlongUnknownSizeResponsesAndReflectedCredentialFields() = runBlocking {
        val tooLarge = object : ResponseBody() {
            override fun contentType() = null
            override fun contentLength() = -1L
            private val bytes = Buffer().writeUtf8("暂无作业").write(ByteArray(4 * 1024 * 1024))
            override fun source() = bytes
        }
        val data = gateway {
            when (it) {
                HOMEWORK -> reply().newBuilder().body(tooLarge).build()
                COURSES -> reply(courses.replace("数学", "class-private"))
                else -> empty(it)
            }
        }.fetch(cookies)
        assertEquals("changed", data.assignments.status)
        assertEquals("changed", data.courses.status)
        assertFalse("private" in data.encode())
    }

    @Test fun cancellationAbortsBlockedCallWithoutIssuingAnotherRequest() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = CountDownLatch(1)
        val source = LearningGateway(Interceptor { chain ->
            val request = chain.request()
            if (request.url == HOMEWORK.address.toHttpUrl()) {
                started.complete(Unit)
                val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                while (!chain.call().isCanceled() && System.nanoTime() < until) Thread.sleep(5)
                if (chain.call().isCanceled()) cancelled.countDown()
                request.redirect("?repeat=1")
            } else {
                assertTrue(request.url != HOMEWORK.address.toHttpUrl().resolve("?repeat=1"))
                if (request.url == COURSES.address.toHttpUrl()) request.empty(COURSES) else request.empty(EXAMS)
            }
        })
        val job = launch { source.fetch(cookies) }
        withTimeout(3000) { started.await() }
        job.cancelAndJoin()
        assertEquals(0L, cancelled.count)
    }
}
