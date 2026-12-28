package com.sh1roko.sdjupocket.core.network

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class CancellableCallTest {
    private val request = Request.Builder().url("https://example.invalid/placeholder").build()

    @Test fun cancellationInterruptsAnInFlightCallAndStopsTheNextHop() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val released = CountDownLatch(1)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            entered.complete(Unit)
            while (!chain.call().isCanceled() && !released.await(10, TimeUnit.MILLISECONDS)) Unit
            throw IOException("interrupted")
        }.build()
        val first = client.newCall(request)
        val other = client.newCall(request)
        var reachedNext = false
        val job = launch {
            first.consumeCancellable { it.code }
            reachedNext = true
        }
        try {
            withTimeout(5_000) { entered.await() }
            job.cancel()
            assertTrue(first.isCanceled())
            withTimeout(5_000) { job.join() }
            assertFalse(other.isCanceled())
            assertFalse(reachedNext)
        } finally {
            released.countDown()
        }
    }

    @Test fun successfulConsumptionAndParserFailuresReturnToTheCaller() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor {
            Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").body("payload".toResponseBody()).build()
        }.build()
        assertEquals("payload", client.newCall(request).consumeCancellable { it.body!!.string() })
        val failure = runCatching {
            client.newCall(request).consumeCancellable<Unit> { throw IOException("parse") }
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals("parse", failure?.message)
    }
}
