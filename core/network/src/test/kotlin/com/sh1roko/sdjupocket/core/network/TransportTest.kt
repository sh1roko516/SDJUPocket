package com.sh1roko.sdjupocket.core.network

import java.io.IOException
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
