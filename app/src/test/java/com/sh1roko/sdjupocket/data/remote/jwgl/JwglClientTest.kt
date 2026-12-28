package com.sh1roko.sdjupocket.data.remote.jwgl

import com.sh1roko.sdjupocket.data.model.SchedulePayload
import com.sh1roko.sdjupocket.data.model.JwglException
import com.sh1roko.sdjupocket.data.model.ScheduleAuthExpiredException
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import java.io.IOException
import java.time.YearMonth
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.Call
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class JwglClientTest {
    private val month = YearMonth.of(2026, 11)

    private fun client(intercept: (Interceptor.Chain) -> Response): JwglClient {
        val http = OkHttpClient.Builder().addInterceptor { intercept(it) }.build()
        return JwglClient(CasClient(http), http)
    }

    private fun Interceptor.Chain.reply(status: Int, payload: String) =
        Response.Builder().request(request()).protocol(Protocol.HTTP_1_1).code(status)
            .message("fixture").body(payload.toResponseBody()).build()

    @Test fun scheduleTransportUsesTheSuppliedMonthAndSchoolHeaders() = runBlocking {
        val client = client { chain ->
            val request = chain.request()
            assertEquals("2026-11", request.url.queryParameter("date"))
            assertEquals("school", request.header("X-Id-Token"))
            assertEquals("school", request.header("X-FORWARD-ID-TOKEN"))
            assertEquals("JWTToken  school", request.header("Authorization"))
            chain.reply(200, "{}")
        }
        assertEquals("{}", client.fetchSchedulesRaw("school", month))
    }

    @Test fun emptyLoginRedirectRenewsAuthenticationButServerFailureDoesNot() = runBlocking {
        for (status in listOf(302, 401, 403, 500, 200)) {
            val client = client { it.reply(status, "") }
            val error = runCatching { client.fetchSchedulesRaw("school", month) }.exceptionOrNull()
            if (status in listOf(302, 401, 403)) assertTrue(error is ScheduleAuthExpiredException)
            else assertTrue(error is JwglException)
        }
    }

    @Test fun boundedResponsesIncludeChunkedBodiesAndPermitTheExactLimit() = runBlocking {
        val max = SchedulePayload.MAX_BYTES
        val exact = "x".repeat(max)
        assertEquals(exact, client { it.reply(200, exact) }.fetchSchedulesRaw("school", month))
        val large = exact + "x"
        val unknown = object : okhttp3.ResponseBody() {
            private val buffer = okio.Buffer().writeUtf8(large)
            override fun contentType() = null
            override fun contentLength() = -1L
            override fun source() = buffer
        }
        for (body in listOf(large.toResponseBody(), unknown)) {
            val client = client { it.reply(200, "").newBuilder().body(body).build() }
            val error = runCatching { client.fetchSchedulesRaw("school", month) }.exceptionOrNull()
            assertTrue(error is JwglException && error.message.orEmpty().contains("1 MiB"))
        }
    }

    @Test fun cancellingScheduleFetchAbortsTheUnderlyingCall() = runBlocking {
        val entered = CompletableDeferred<Call>()
        val released = CountDownLatch(1)
        val client = client { chain ->
            entered.complete(chain.call())
            while (!chain.call().isCanceled() && !released.await(10, TimeUnit.MILLISECONDS)) { /* wait for Call.cancel() */ }
            throw IOException("interrupted")
        }
        val job = launch { client.fetchSchedulesRaw("school", month) }
        try {
            val call = withTimeout(5_000) { entered.await() }
            job.cancel()
            assertTrue(call.isCanceled())
            withTimeout(5_000) { job.join() }
        } finally {
            released.countDown()
        }
    }
}
