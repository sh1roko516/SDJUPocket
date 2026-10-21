package com.sh1roko.sdjupocket.data.remote.atrust

import okhttp3.Interceptor
import okhttp3.Response

/**
 * aTrust + epay 专用拦截器：
 * - 请求前按 host 从 [ManualCookieStore] 拼出 Cookie 头，并把整跳日志打到 logcat（tag=EpayHttp）
 * - 响应后解析 Set-Cookie 存回表里，并打印
 *
 * 只挂在专用 OkHttpClient 上（cookieJar(NO_COOKIES)），不影响 mportal/jwgl。
 */
class ManualCookieInterceptor(private val store: ManualCookieStore) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val host = original.url.host
        val manual = store.cookieHeader(host)
        val request = if (manual != null) {
            original.newBuilder().header("Cookie", manual).build()
        } else {
            original
        }
        android.util.Log.i(
            "EpayHttp",
            "-> " + request.method + " " + request.url + "  Cookie=" + (request.header("Cookie") ?: "<none>"),
        )
        val response = chain.proceed(request)
        val setCookies = response.headers("Set-Cookie")
        if (setCookies.isNotEmpty()) {
            store.save(host, setCookies)
            android.util.Log.i(
                "EpayHttp",
                "<- " + response.code + " " + original.url + "  Set-Cookie=" +
                    setCookies.joinToString(" | ") { it.substringBefore(";") },
            )
        } else {
            android.util.Log.i("EpayHttp", "<- " + response.code + " " + original.url + "  (no Set-Cookie)")
        }
        return response
    }
}
