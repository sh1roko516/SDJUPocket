package com.sh1roko.sdjupocket.core.network

import java.io.IOException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Runs on each network hop, before any host-specific manual cookie injector. */
fun interface RequestPolicy {
    fun prepare(initial: Request, request: Request): Request
}

fun RequestPolicy.interceptor() = Interceptor { chain ->
    chain.proceed(prepare(chain.call().request(), chain.request()))
}

data class Reply(val status: Int, val headers: Headers, val bytes: ByteArray, val redirect: Boolean)

class ResponseTooLarge : IOException()
class NetworkAccessDenied : IOException()

fun interface Transport {
    suspend fun fetch(request: Request, byteLimit: Int): Reply
}

/**
 * On Android DNS can fail with SecurityException. OkHttp rethrows non-IO errors on
 * its worker after invoking the callback. Convert the denial outside its retry loop,
 * including redirects. Install on the actual client before wrapping its Call.Factory.
 */
fun OkHttpClient.Builder.handleNetworkDenial() = apply {
    interceptors().add(0, Interceptor { chain ->
        try {
            chain.proceed(chain.request())
        } catch (_: SecurityException) {
            throw NetworkAccessDenied()
        }
    })
}

/** Only bounded, fully consumed responses cross the suspension point. */
class BoundedTransport(private val calls: Call.Factory) : Transport {
    override suspend fun fetch(request: Request, byteLimit: Int): Reply {
        require(byteLimit >= 0)
        return suspendCancellableCoroutine { continuation ->
            val call = calls.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWith(Result.failure(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching {
                        response.use {
                            val bytes = if (it.isSuccessful) {
                                val body = it.body ?: throw IOException("Missing body")
                                if (body.contentLength() > byteLimit || body.source().request(byteLimit + 1L)) {
                                    throw ResponseTooLarge()
                                }
                                body.bytes()
                            } else ByteArray(0)
                            Reply(it.code, it.headers, bytes, it.isRedirect)
                        }
                    })
                }
            })
        }
    }
}
