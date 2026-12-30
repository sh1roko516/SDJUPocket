package com.sh1roko.sdjupocket.dev

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Cookie
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class SchoolTransportTest {
    private val url = "https://school.example.invalid/api/courses"
    private val operation = "demo.enrolments.read"
    private val fall = mapOf("term" to "fall")
    private val route = SchoolRoute(url, mapOf("term" to setOf("fall", "spring")))
    private val secret = "mock-private-fixture"

    private fun cookie(host: String = "school.example.invalid") =
        Cookie.Builder().name("session").value(secret).hostOnlyDomain(host).secure()

    private fun proxy(
        session: () -> Cookie? = { cookie().build() },
        responder: (Request) -> Response,
    ) = SchoolHttpTransport(
        mapOf(operation to route), { _, _ -> session() }, Interceptor { responder(it.request()) },
    )

    private fun Request.reply(
        code: Int = 200,
        data: ByteArray = "[]".encodeToByteArray(),
        type: String = "application/json",
    ) = Response.Builder().request(this).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
        .header("Content-Type", type).body(data.toResponseBody()).build()

    private suspend fun expect(reason: SchoolError, block: suspend () -> String) {
        val failure = runCatching { block() }.exceptionOrNull() as? SchoolFailure
        assertEquals(reason, failure?.reason)
        assertNull(failure?.message)
        assertNull(failure?.cause)
    }

    @Test fun demoReturnsDifferentDataIncludingSuccessfulEmptyResults() = runBlocking {
        val first = DemoSchoolTransport.query("a", operation, fall)
        val second = DemoSchoolTransport.query("b", operation, fall)
        assertTrue(first.contains("高等数学"))
        assertTrue(second.contains("工程制图"))
        assertFalse(second.contains("高等数学"))
        assertFalse(first.contains("fixture"))
        assertEquals("""{"term":"spring","courses":[]}""",
            DemoSchoolTransport.query("b", operation, mapOf("term" to "spring")))
        expect(SchoolError.EXPIRED) { DemoSchoolTransport.query("unknown", operation, fall) }
    }

    @Test fun routesRejectUrlOverridesCredentialsAndInexactParametersBeforeResolvingAccount() = runBlocking {
        for (bad in listOf("http://s.invalid/a", "https://x@s.invalid/a", "$url#frag", "$url?op=write",
            "$url/../secret", "$url/%2fadmin", "https://s.invalid:777/a")) {
            assertThrows(IllegalArgumentException::class.java) { SchoolRoute(bad, emptyMap()) }
        }
        val transport = proxy({ error("Must not access account") }) { error("Must not fetch") }
        for (params in listOf(emptyMap(), fall + ("url" to url), fall + ("Cookie" to "x"),
            mapOf("term" to "fall&op=write"), mapOf("term" to "FALL"))) {
            expect(SchoolError.DENIED) { transport.query("a", operation, params) }
        }
        expect(SchoolError.DENIED) { transport.query("a", "demo.enrolments.write", fall) }
    }

    @Test fun refusesWrongHostPathOrExpiredCredentials() = runBlocking {
        for (invalid in listOf(cookie("other.invalid"), cookie().path("/other"), cookie().domain("example.invalid"))) {
            val transport = proxy({ invalid.build() }) { error("Must not fetch") }
            expect(SchoolError.DENIED) { transport.query("a", operation, fall) }
        }
        val expired = proxy({ cookie().expiresAt(1).build() }) { error("Must not fetch") }
        expect(SchoolError.EXPIRED) { expired.query("a", operation, fall) }
    }

    @Test fun onlyBodyCrossesBoundaryAndImmutableRequestIsReadOnly() = runBlocking {
        val transport = proxy { request ->
            assertEquals("GET", request.method)
            assertEquals("$url?term=fall", request.url.toString())
            assertEquals("session=$secret", request.header("Cookie"))
            assertEquals("identity", request.header("Accept-Encoding"))
            request.reply().newBuilder()
                .header("Set-Cookie", "session=other")
                .header("X-Private", secret).build()
        }
        repeat(2) { assertEquals("[]", transport.query("a", operation, fall)) }
    }

    @Test fun redirectsFailuresAndNetworkExceptionsHaveNoDetail() = runBlocking {
        for (status in listOf(204, 206, 301, 302, 307, 401, 403, 500)) {
            var calls = 0
            val transport = proxy {
                calls++
                it.reply(status).newBuilder().header("Location", "https://other.invalid/$secret").build()
            }
            val reason = when (status) {
                401 -> SchoolError.EXPIRED
                403 -> SchoolError.DENIED
                else -> SchoolError.UNAVAILABLE
            }
            expect(reason) { transport.query("a", operation, fall) }
            assertEquals(1, calls)
        }
        expect(SchoolError.UNAVAILABLE) { proxy { throw IOException(secret) }.query("a", operation, fall) }
        expect(SchoolError.UNAVAILABLE) { proxy { throw SecurityException(secret) }.query("a", operation, fall) }
    }

    @Test fun enforcesByteLimitUtf8AndResponseHygiene() = runBlocking {
        val exact = "\"" + "读".repeat(682) + "\""
        assertEquals(exact, proxy { it.reply(data = exact.encodeToByteArray()) }.query("a", operation, fall))
        for (responder in listOf<(Request) -> Response>(
            { it.reply(data = "$exact ".encodeToByteArray()) },
            { it.reply(data = byteArrayOf(-1)) },
            { it.reply(data = secret.encodeToByteArray()) },
            { it.reply(type = "text/html") },
            { it.reply(type = "application/json; charset=gbk") },
            { it.reply().newBuilder().header("Content-Encoding", "gzip").build() },
            { it.reply().newBuilder().addHeader("Content-Type", "text/plain").build() },
        )) {
            expect(SchoolError.UNAVAILABLE) { proxy(responder = responder).query("a", operation, fall) }
        }
    }

    @Test fun cancellingQueryCancelsOnlyTheCurrentHttpCall() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = CountDownLatch(1)
        val transport = SchoolHttpTransport(
            mapOf(operation to route), { _, _ -> cookie().build() }, Interceptor { chain ->
                if (!started.isCompleted) {
                    started.complete(Unit)
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                    while (!chain.call().isCanceled() && System.nanoTime() < deadline) Thread.sleep(5)
                    if (chain.call().isCanceled()) cancelled.countDown()
                }
                chain.request().reply()
            },
        )
        val job = launch { transport.query("a", operation, fall) }
        withTimeout(3000L) { started.await() }
        job.cancelAndJoin()
        assertEquals(0L, cancelled.count)
        assertEquals("[]", transport.query("a", operation, fall))
    }
}
