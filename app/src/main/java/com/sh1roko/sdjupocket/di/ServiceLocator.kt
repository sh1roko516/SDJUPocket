package com.sh1roko.sdjupocket.di

import android.content.Context
import com.sh1roko.sdjupocket.data.local.JwglCacheStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.remote.buildHttpClient
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import com.sh1roko.sdjupocket.data.remote.jwgl.JwglClient
import com.sh1roko.sdjupocket.data.remote.mportal.MportalClient
import com.sh1roko.sdjupocket.data.remote.mportal.PersistentCookieJar
import com.sh1roko.sdjupocket.data.repository.AuthRepository
import com.sh1roko.sdjupocket.data.repository.DadaRepository
import com.sh1roko.sdjupocket.data.repository.ScheduleRepository

/**
 * 极简手动 DI（暂不引入 Hilt，减少构建风险）。
 * 在 [com.sh1roko.sdjupocket.PocketMotorApp.onCreate] 里调用 [init]。
 */
object ServiceLocator {

    private lateinit var appContext: Context

    fun init(context: Context) {
        if (!::appContext.isInitialized) {
            appContext = context.applicationContext
        }
    }

    private val sessionStore: SessionStore by lazy { SessionStore(appContext) }

    private val cookieJar: PersistentCookieJar by lazy { PersistentCookieJar(sessionStore) }

    private val httpClient by lazy { buildHttpClient(cookieJar) }

    private val casClient by lazy { CasClient(httpClient) }

    private val mportalClient by lazy { MportalClient(httpClient) }

    private val jwglCacheStore by lazy { JwglCacheStore(appContext) }

    /** 教务 CAS 回调需要**不跟随 302**，才能从 Location 里取 idToken */
    private val noRedirectHttpClient by lazy {
        httpClient.newBuilder().followRedirects(false).build()
    }

    private val jwglClient by lazy { JwglClient(casClient, noRedirectHttpClient) }

    val scheduleRepository: ScheduleRepository by lazy {
        ScheduleRepository(jwglClient, jwglCacheStore, sessionStore)
    }

    val authRepository: AuthRepository by lazy {
        AuthRepository(casClient, mportalClient, sessionStore, cookieJar, scheduleRepository)
    }

    val dadaRepository: DadaRepository by lazy { DadaRepository(mportalClient) }
}
