package com.sh1roko.sdjupocket.di

import android.content.Context
import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.ElecTokenStore
import com.sh1roko.sdjupocket.data.local.EpaySessionStore
import com.sh1roko.sdjupocket.data.local.HistorySyncStore
import com.sh1roko.sdjupocket.data.local.JwglCacheStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.remote.atrust.ATrustClient
import com.sh1roko.sdjupocket.data.remote.atrust.ManualCookieInterceptor
import com.sh1roko.sdjupocket.data.remote.atrust.ManualCookieStore
import com.sh1roko.sdjupocket.data.remote.buildHttpClient
import com.sh1roko.sdjupocket.data.remote.card.CardDataSource
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import com.sh1roko.sdjupocket.data.remote.elec.ElecApiDataSource
import com.sh1roko.sdjupocket.data.remote.elec.ElecWxClient
import com.sh1roko.sdjupocket.data.remote.energy.ElectricityDataSource
import com.sh1roko.sdjupocket.data.remote.epay.EpayCardDataSource
import com.sh1roko.sdjupocket.data.remote.epay.EpayClient
import com.sh1roko.sdjupocket.data.remote.epay.EpayElectricityDataSource
import com.sh1roko.sdjupocket.data.remote.epay.EpaySession
import com.sh1roko.sdjupocket.data.remote.jwgl.JwglClient
import com.sh1roko.sdjupocket.data.remote.seat.SeatClient
import com.sh1roko.sdjupocket.data.remote.jwgl.JwglWeb
import com.sh1roko.sdjupocket.data.remote.mportal.MportalClient
import com.sh1roko.sdjupocket.data.remote.mportal.PersistentCookieJar
import com.sh1roko.sdjupocket.data.remote.study.StudyLogin
import com.sh1roko.sdjupocket.data.repository.AcademicRepository
import com.sh1roko.sdjupocket.data.repository.AuthRepository
import com.sh1roko.sdjupocket.data.repository.CardRepository
import com.sh1roko.sdjupocket.data.repository.DadaRepository
import com.sh1roko.sdjupocket.data.repository.ElectricityRepository
import com.sh1roko.sdjupocket.data.repository.ScheduleRepository
import com.sh1roko.sdjupocket.data.session.SessionManager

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
        com.sh1roko.sdjupocket.data.session.DebugTrace.init(appContext)
    }

    internal val studyLogin by lazy { StudyLogin(appContext) }
    val sessionStore: SessionStore by lazy { SessionStore(appContext) }

    /** 账号密码加密存储（Android Keystore），供会话过期时静默续期 */
    private val credentialStore: CredentialStore by lazy { CredentialStore(appContext) }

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

    internal fun seatClient() = SeatClient(sessionStore, credentialStore)

    internal fun academicRepository() = AcademicRepository(JwglWeb(sessionStore, credentialStore), appDatabase)

    val scheduleRepository: ScheduleRepository by lazy {
        ScheduleRepository(jwglClient, jwglCacheStore, sessionStore, appDatabase) { sessionManager }
    }

    val authRepository: AuthRepository by lazy {
        AuthRepository(
            casClient = casClient,
            mportalClient = mportalClient,
            sessionStore = sessionStore,
            cookieJar = cookieJar,
            scheduleRepository = scheduleRepository,
            epaySession = epaySession,
            credentialStore = credentialStore,
            sessionManager = sessionManager,
            elecTokenStore = elecTokenStore,
            context = appContext,
        )
    }

    private val miniCardClient by lazy {
        ElecWxClient(httpClient.newBuilder()
            .followRedirects(false)
            .callTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
            .build())
    }

    internal fun dadaRepository() = DadaRepository(
        mportalClient, sessionManager, sessionStore, { epayClient },
        elecTokenStore, miniCardClient, { appDatabase },
    ) { owner, generation -> electricityRepository.renewToken(owner, generation) }

    /**
     * 统一会话管理：请求前检查 + 过期静默续期（Lazily 依赖 repositories，用 lambda 打断循环）。
     */
    val sessionManager: SessionManager by lazy {
        SessionManager(
            credentials = credentialStore,
            casClient = casClient,
            mportalClient = mportalClient,
            sessionStore = sessionStore,
            cookieJar = cookieJar,
            scheduleTokenValid = { scheduleRepository.hasValidToken() },
            epayReady = { epaySession.isReady() },
            scheduleTokenRefresh = { username, password ->
                scheduleRepository.refreshToken(username, password)
            },
            epayWarmUp = { username, password ->
                runCatching { epaySession.warmUp(username, password) }
                Unit
            },
        )
    }

    // ---------------- 本地库（宿舍用电 / 校园卡） ----------------

    /** 手写 SQLite（见 AppDatabase 注释：本轮不用 Room+KSP） */
    val appDatabase: AppDatabase by lazy { AppDatabase(appContext) }

    // ---------------- aTrust + epay（校园卡 / 宿舍电费真实数据） ----------------

    private val epaySessionStore by lazy { EpaySessionStore(appContext) }

    /**
     * aTrust/epay 专用 cookie 表（手写，不走 OkHttp CookieJar）：
     * 这条链路的 cookie 是 host-only，OkHttp 持久化会丢 domain；手写表与 node/requests 行为一致。
     */
    private val manualCookieStore by lazy { ManualCookieStore(epaySessionStore, sessionStore) }

    /**
     * aTrust/epay 专用 OkHttp：关掉 CookieJar，改用 [ManualCookieInterceptor] 维护 cookie 表并逐跳打日志。
     * 必须用 **network interceptor**：应用拦截器只能看到重定向链的最终响应，
     * 而 sdp_app_session-443 恰恰是 verify 302 那一跳的 Set-Cookie。
     */
    private val atrustHttpClient by lazy {
        httpClient.newBuilder()
            .cookieJar(okhttp3.CookieJar.NO_COOKIES)
            .addNetworkInterceptor(ManualCookieInterceptor(manualCookieStore))
            .build()
    }

    /** CAS 回调要抓 Location，不能跟随 302 */
    private val atrustNoRedirectHttpClient by lazy {
        atrustHttpClient.newBuilder().followRedirects(false).build()
    }

    private val atrustClient by lazy {
        ATrustClient(atrustHttpClient, atrustNoRedirectHttpClient, casClient)
    }

    private val epayClient by lazy { EpayClient(atrustHttpClient, casClient) }

    val epaySession: EpaySession by lazy {
        EpaySession(atrustClient, epayClient, epaySessionStore, manualCookieStore)
    }

    // ---------------- 电机一卡通 电费（M9b，token 由 LSPosed 模块广播提供） ----------------

    /** 电费令牌 + 模块心跳（Receiver 与 UI 共用） */
    val elecTokenStore: ElecTokenStore by lazy { ElecTokenStore(appContext) }

    /** 电机一卡通 接口客户端（Receiver 换 token / 数据源查询共用） */
    val elecWxClient: ElecWxClient by lazy { ElecWxClient(httpClient) }

    private val elecApiDataSource: ElecApiDataSource by lazy {
        ElecApiDataSource(elecWxClient, elecTokenStore) { epaySession.roomNo }
    }

    /** 备用数据源：aTrust + epay 电费 */
    private val electricityDataSource: ElectricityDataSource by lazy {
        EpayElectricityDataSource(epayClient, epaySession)
    }

    private val cardDataSource: CardDataSource by lazy {
        EpayCardDataSource(epayClient, epaySession)
    }

    private val historySyncStore by lazy { HistorySyncStore(appContext) }

    val electricityRepository: ElectricityRepository by lazy {
        ElectricityRepository(
            db = appDatabase,
            elecApiDataSource = elecApiDataSource,
            epayDataSource = electricityDataSource,
            sessionStore = sessionStore,
            epaySession = epaySession,
            tokenStore = elecTokenStore,
            wxClient = elecWxClient,
            historyStore = historySyncStore,
            runtimeFactory = { com.sh1roko.sdjupocket.data.runtime.ImportedElectricityRuntime(appContext) },
        ) { sessionManager }
    }

    val cardRepository: CardRepository by lazy {
        CardRepository(appDatabase, cardDataSource, sessionStore, historySyncStore) { sessionManager }
    }
}
