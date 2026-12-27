package com.sh1roko.sdjupocket.data.remote.atrust

import okhttp3.Interceptor
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.Response

/**
 * aTrust + epay 专用拦截器：
 * - 请求前按 host 从 [ManualCookieStore] 拼出 Cookie 头
 * - 响应后解析 Set-Cookie 存回表里
 *
 * 只挂在专用 OkHttpClient 上（cookieJar(NO_COOKIES)），不影响 mportal/jwgl。
 */
class ManualCookieInterceptor(private val store: ManualCookieStore) : Interceptor {

    private val debug = com.sh1roko.sdjupocket.BuildConfig.DEBUG

    private fun HttpUrl.allowsSession() = isHttps && port == 443 && username.isEmpty() && password.isEmpty() &&
        host in sessionHosts

    internal fun prepare(original: Request, generation: Long): Request {
        if (!store.isCurrent(generation)) throw java.io.IOException("会话已失效")
        // Only the destination's own cookies may be attached. Keep HTTP redirect hops anonymous.
        val url = original.url
        val manual = if (url.allowsSession()) store.cookieHeader(url.host, generation) else null
        return original.newBuilder().apply {
            removeHeader("Cookie")
            if (manual != null) header("Cookie", manual)
        }.build()
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val generation = store.requestGeneration()
        val request = prepare(original, generation)
        if (debug) {
            android.util.Log.i(
                "EpayHttp",
                "-> " + request.method + " " + request.url.host + request.url.encodedPath,
            )
        }
        val response = chain.proceed(request)
        val setCookies = response.headers("Set-Cookie")
        if (request.url.allowsSession() && setCookies.isNotEmpty()) {
            store.save(request.url.host, setCookies, generation)
            if (debug) {
                android.util.Log.i(
                    "EpayHttp",
                    "<- " + response.code + " " + original.url.host + original.url.encodedPath,
                )
            }
        } else if (debug) {
            android.util.Log.i("EpayHttp", "<- " + response.code + " " + original.url.host + original.url.encodedPath)
        }
        return response
    }

    private companion object {
        val sessionHosts = setOf(
            "atrust.sdju.edu.cn", "authserver.sdju.edu.cn", "card.sdju.edu.cn", "ehall.sdju.edu.cn", "mnews.sdju.edu.cn",
        )
    }
}
