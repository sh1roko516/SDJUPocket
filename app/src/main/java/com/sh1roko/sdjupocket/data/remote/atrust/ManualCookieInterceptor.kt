package com.sh1roko.sdjupocket.data.remote.atrust

import okhttp3.Interceptor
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

    override fun intercept(chain: Interceptor.Chain): Response {
        // 注意：network interceptor 里不能改 host/port（OkHttp 会抛
        // "must retain the same host and port"）。aTrust 那一跳 http://card.sdju.edu.cn/
        // 的明文重定向由 res/xml/network_security_config.xml 只对该域名放开 cleartext 来解决。
        val original = chain.request()
        val generation = store.requestGeneration()
        if (!store.isCurrent(generation)) throw java.io.IOException("会话已失效")
        val host = original.url.host
        val manual = store.cookieHeader(host, generation)
        val request = if (manual != null) {
            original.newBuilder().header("Cookie", manual).build()
        } else {
            original
        }
        if (debug) {
            android.util.Log.i(
                "EpayHttp",
                "-> " + request.method + " " + request.url.host + request.url.encodedPath,
            )
        }
        val response = chain.proceed(request)
        val setCookies = response.headers("Set-Cookie")
        if (setCookies.isNotEmpty()) {
            store.save(host, setCookies, generation)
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
}
