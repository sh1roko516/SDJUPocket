package com.sh1roko.sdjupocket.core.network

import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

class TransportTest {
    private fun server(test: (ServerSocket, OkHttpClient, Request) -> Unit) {
        ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5000
            val request = Request.Builder().url("http://127.0.0.1:${server.localPort}/").build()
            val client = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build()
            try {
                test(server, client, request)
            } finally {
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            }
        }
    }

    private fun read(body: String, length: String = ""): String {
        var result = ""
        server { socket, client, request ->
            val responder = kotlin.concurrent.thread {
                socket.accept().use {
                    val input = it.getInputStream().bufferedReader()
                    while (!input.readLine().isNullOrEmpty()) Unit
                    it.getOutputStream().write("HTTP/1.1 200 OK\r\nConnection: close\r\n$length\r\n$body".toByteArray())
                }
            }
            result = runBlocking { BoundedTransport(client).fetch(request, 3).bytes.decodeToString() }
            responder.join()
        }
        return result
    }

    @Test fun limitAppliesEvenWithoutDeclaredLength() {
        assertEquals("abc", read("abc"))
        assertThrows(ResponseTooLarge::class.java) { read("abcd") }
        assertThrows(ResponseTooLarge::class.java) { read("a", "Content-Length: 50\r\n") }
        assertThrows(IOException::class.java) { read("a", "Content-Length: 3\r\n") }
    }

    @Test fun dnsPermissionDenialReachesTheCallerWithoutEscapingTheWorkerThread() {
        val uncaught = AtomicReference<Throwable>()
        val workers = CopyOnWriteArrayList<Thread>()
        val pool = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "denied-dns-test").apply {
                workers.add(this)
                uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { _, failure -> uncaught.set(failure) }
            }
        }
        val client = OkHttpClient.Builder()
            .handleNetworkDenial()
            .dispatcher(Dispatcher(pool))
            .proxy(Proxy.NO_PROXY)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> = throw SecurityException("denied by system")
            }).build()
        val request = Request.Builder().url("https://example.invalid/").build()
        val failure = try {
            runCatching { runBlocking { BoundedTransport(client).fetch(request, 64) } }.exceptionOrNull()
        } finally {
            pool.shutdown()
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS))
            // Executor termination can precede the uncaught exception handler.
            for (worker in workers) {
                worker.join(5_000)
                assertFalse(worker.isAlive)
            }
            client.connectionPool.evictAll()
        }
        assertNull(uncaught.get())
        assertTrue(failure is NetworkAccessDenied)
        assertFalse(failure?.message.orEmpty().contains("denied by system"))
    }

    @Test fun idlePeerTimesOut() = server { _, client, request ->
        val slow = BoundedTransport(client.newBuilder().readTimeout(200, TimeUnit.MILLISECONDS).build())
        assertThrows(SocketTimeoutException::class.java) { runBlocking { slow.fetch(request, 3) } }
    }

    @Test fun cancellationClosesInFlightSocket() = server { socket, client, request ->
        runBlocking {
            val job = launch(start = CoroutineStart.UNDISPATCHED) { BoundedTransport(client).fetch(request, 3) }
            socket.accept().use {
                it.soTimeout = 3000
                val input = it.getInputStream().bufferedReader()
                while (!input.readLine().isNullOrEmpty()) Unit
                job.cancelAndJoin()
                assertEquals(-1, input.read())
            }
        }
    }
}
