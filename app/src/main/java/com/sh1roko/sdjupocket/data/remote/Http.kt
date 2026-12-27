package com.sh1roko.sdjupocket.data.remote

import com.sh1roko.sdjupocket.core.network.RequestPolicy
import com.sh1roko.sdjupocket.core.network.interceptor
import com.sh1roko.sdjupocket.data.remote.atrust.ManualCookieInterceptor
import com.sh1roko.sdjupocket.data.remote.atrust.ManualCookieStore
import java.io.IOException
import okhttp3.OkHttpClient
import com.sh1roko.sdjupocket.data.remote.mportal.PersistentCookieJar
import java.util.concurrent.TimeUnit

/**
 * 统一 UA：**必须是桌面 Chrome UA**。
 * aTrust 对非浏览器 / 移动 UA 会返回 200 + JS 挑战页（不是 302）；
 * Python 参考实现用这个 UA 全链路可用（CAS / aTrust / epay / card 域）。
 */
const val USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

private val originHeaders = listOf(
    "Authorization", "sw-authorization", "X-Id-Token", "X-FORWARD-ID-TOKEN",
    "loginUserToken", "loginToken", "x-csrf-token", "Referer", "Origin",
)

internal val campusPolicy = RequestPolicy { original, request ->
    val initial = original.url
    val target = request.url
    if (initial.scheme == target.scheme && initial.host == target.host && initial.port == target.port) {
        request
    } else {
        if (request.body != null) throw IOException("禁止跨站转发请求体")
        // CookieJar 已按目标地址筛选 Cookie。手动 Cookie 在该策略之后按目标主机添加。
        request.newBuilder().apply {
            if (original.header("Cookie") != null) removeHeader("Cookie")
            originHeaders.forEach { removeHeader(it) }
        }.build()
    }
}

private fun campusClient() = OkHttpClient.Builder()
    .addNetworkInterceptor(campusPolicy.interceptor())
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .writeTimeout(20, TimeUnit.SECONDS)
    .callTimeout(30, TimeUnit.SECONDS)
    .retryOnConnectionFailure(true)

fun buildHttpClient(cookieJar: PersistentCookieJar): OkHttpClient =
    campusClient().cookieJar(cookieJar).addInterceptor(cookieJar::intercept).build()

internal fun buildATrustClient(store: ManualCookieStore): OkHttpClient =
    campusClient().addNetworkInterceptor(ManualCookieInterceptor(store)).build()
