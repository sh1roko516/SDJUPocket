package com.sh1roko.sdjupocket.data.remote

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** 统一 UA（服务端对 UA 有校验，用浏览器/移动端 UA 更稳） */
const val USER_AGENT =
    "Mozilla/5.0 (Linux; Android 16; PocketMotor) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

fun buildHttpClient(cookieJar: okhttp3.CookieJar): OkHttpClient =
    OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
