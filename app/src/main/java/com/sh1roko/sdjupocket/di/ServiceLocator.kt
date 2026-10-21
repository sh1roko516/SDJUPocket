package com.sh1roko.sdjupocket.di

import android.content.Context
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.remote.buildHttpClient
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import com.sh1roko.sdjupocket.data.remote.mportal.MportalClient
import com.sh1roko.sdjupocket.data.remote.mportal.PersistentCookieJar
import com.sh1roko.sdjupocket.data.repository.AuthRepository
import com.sh1roko.sdjupocket.data.repository.DadaRepository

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

    val authRepository: AuthRepository by lazy {
        AuthRepository(casClient, mportalClient, sessionStore, cookieJar)
    }

    val dadaRepository: DadaRepository by lazy { DadaRepository(mportalClient) }
}
