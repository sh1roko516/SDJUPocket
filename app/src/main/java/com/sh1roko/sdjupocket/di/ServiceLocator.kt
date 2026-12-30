package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import android.content.Context
import com.sh1roko.sdjupocket.adapters.sdju.schedule.SdjuScheduleFormat
import com.sh1roko.sdjupocket.adapters.sdju.schedule.SdjuScheduleSource
import com.sh1roko.sdjupocket.data.backup.BackupRepository
import com.sh1roko.sdjupocket.data.backup.LocalWallpaperArchive
import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.ElecTokenStore
import com.sh1roko.sdjupocket.data.local.EpaySessionStore
import com.sh1roko.sdjupocket.data.local.HistorySyncStore
import com.sh1roko.sdjupocket.data.local.JwglCacheStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.SettingsStore
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.remote.atrust.ATrustClient
import com.sh1roko.sdjupocket.data.remote.atrust.ManualCookieStore
import com.sh1roko.sdjupocket.data.remote.buildATrustClient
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
import com.sh1roko.sdjupocket.data.remote.mportal.MportalClient
import com.sh1roko.sdjupocket.data.remote.mportal.PersistentCookieJar
import com.sh1roko.sdjupocket.data.remote.study.StudyLogin
import com.sh1roko.sdjupocket.data.repository.AcademicLocalStore
import com.sh1roko.sdjupocket.data.repository.AuthRepository
import com.sh1roko.sdjupocket.data.repository.CardRepository
import com.sh1roko.sdjupocket.data.repository.DadaRepository
import com.sh1roko.sdjupocket.data.repository.ElectricityRepository
import com.sh1roko.sdjupocket.data.repository.ScheduleRepository
import com.sh1roko.sdjupocket.data.runtime.ElectricityTokenRenewal
import com.sh1roko.sdjupocket.data.runtime.ImportedElectricityRuntime
import com.sh1roko.sdjupocket.data.session.AccountOperation
import com.sh1roko.sdjupocket.data.session.CachedJwglSession
import com.sh1roko.sdjupocket.data.session.SessionManager
import com.sh1roko.sdjupocket.features.study.StudyCapabilities
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.school.ScheduleAdapter
import com.sh1roko.sdjupocket.school.SchoolServices
import com.sh1roko.sdjupocket.school.SchoolSources
import com.sh1roko.sdjupocket.school.SchoolVisit
import kotlinx.coroutines.flow.StateFlow
import com.sh1roko.sdjupocket.contracts.card.CardService
import com.sh1roko.sdjupocket.contracts.electricity.ElectricityService
import com.sh1roko.sdjupocket.contracts.electricity.ElectricitySource
import com.sh1roko.sdjupocket.features.card.CardCapabilities
import com.sh1roko.sdjupocket.features.card.CardRegistration
import com.sh1roko.sdjupocket.features.electricity.ElectricityCapabilities
import com.sh1roko.sdjupocket.features.electricity.ElectricityRegistration

/**
 * 极简手动 DI（暂不引入 Hilt，减少构建风险）。
 * 在 [com.sh1roko.sdjupocket.PocketMotorApp.onCreate] 里调用 [init]。
 */
object ServiceLocator {

    private lateinit var appContext: Context

    @Synchronized
    fun init(context: Context) {
        if (!::appContext.isInitialized) {
            appContext = context.applicationContext
        }
        com.sh1roko.sdjupocket.data.session.DebugTrace.init(appContext)
    }

    internal val plugins by lazy { com.sh1roko.sdjupocket.extensions.PluginStore.create(appContext) }
    internal val workspaces by lazy { com.sh1roko.sdjupocket.workspace.WorkspaceStore.create(appContext) }
    internal val modules by lazy { ModuleStore.get(appContext) }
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

    private val jwglSession by lazy { CachedJwglSession(sessionStore, jwglCacheStore, jwglClient) }

    // Register a single family. Neither inspecting the directory nor reading a local timetable
    // resolves a credential, opens a network client or requests an authenticated session.
    private val schools by lazy {
        val sdju = SchoolAdapters(
            SchoolServices.Sdju,
            sdjuNotices(sessionStore) { credentialStore },
            ScheduleAdapter(SdjuScheduleFormat, SdjuScheduleFormat.calendar) { generation, checkAccess ->
                SdjuScheduleSource { month ->
                    checkAccess()
                    sessionManager.run(SessionManager.Scope.JWGL, generation) {
                        checkAccess()
                        jwglClient.fetchSchedulesRaw(jwglSession.token(generation), month)
                    }.also { checkAccess() }
                }
            },
            sdjuAcademics(sessionStore) { credentialStore },
        )
        SchoolDirectory(modules, sdju)
    }
    internal val schoolCalendar: SchoolCalendar
        get() = if (::appContext.isInitialized) schools.state.value.source.adapter.calendar else SchoolCalendar.Legacy
    internal val schoolChanges: StateFlow<SchoolSources.Visit<*>> get() = schools.state

    internal fun backupRepository(settings: SettingsStore): BackupRepository {
        val repository = schedules.repository()
        return BackupRepository(
            appContext, sessionStore, settings, appDatabase, { electricityRepository },
            LocalWallpaperArchive(settings.wallpaper), repository.visit, repository::invalidateSchedule,
            repository.owner, repository.generation, workspaces,
        )
    }

    internal val notices by lazy {
        NoticeBindings(
            sessionStore.accounts, modules, schools.project { it.notices },
            account = { sessionStore.loginName },
            index = { it.index(appContext) },
        )
    }

    private val seatHost by lazy { SeatHost(sessionStore, credentialStore, modules) }
    internal fun seatClient() = seatHost.open()

    private val mapHost by lazy { MapHost(appContext, sessionStore.accounts, modules) }
    internal val campusMap get() = mapHost.current()

    private val stationServices by lazy { stationReaders(sessionStore, modules) }
    internal val station get() = stationServices.current()

    private val studyReaders by lazy {
        AccountServices(sessionStore.accounts, modules, Builtin.Study, StudyCapabilities.reader, sessionStore.studyRevisions) {
            studyRuntime(sessionStore, modules, checkCurrent = it)
        }
    }
    internal val study get() = studyReaders.current()

    private val academics by lazy {
        AcademicSessions(
            sessionStore.accounts, modules, schools.project { it.academic },
            login = { sessionStore.loginName },
            displayName = { sessionStore.userName },
            restores = { appDatabase.academicRestores },
            storage = { AcademicLocalStore(it, appDatabase).storage },
        )
    }
    internal val academic get() = academics.current()

    private val schedules by lazy {
        ScheduleSessions(sessionStore, modules) {
            // Capture the source, provider policy and school lifetime together, including A → B → A.
            val visit = schools.state.value
            val family = visit.source.adapter
            ScheduleRepository(
                jwglCacheStore, sessionStore, appDatabase, modules,
                SchoolVisit(visit, family.schedule), family.scheduleProviders,
            )
        }
    }
    internal val schedule get() = schedules.current()
    internal fun openCalendar(uri: android.net.Uri): java.io.InputStream {
        require(uri.scheme == "content") { "请从系统文件选择器选择日历文件" }
        return checkNotNull(appContext.contentResolver.openInputStream(uri))
    }

    val authRepository: AuthRepository by lazy {
        AuthRepository(
            mportalClient = mportalClient,
            sessionStore = sessionStore,
            cookieJar = cookieJar,
            jwgl = jwglSession,
            epaySession = { epaySession },
            credentialStore = credentialStore,
            sessionManager = sessionManager,
            moduleStore = { modules },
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

    internal fun dadaRepository(operation: AccountOperation) = DadaRepository(
        mportalClient, sessionManager, sessionStore, { epayClient },
        elecTokenStore, miniCardClient, { appDatabase }, operation,
    ) { owner, generation ->
        electricityRenewal.renewToken(owner, generation, operation)
    }

    private val sessionManager: SessionManager by lazy {
        SessionManager(credentialStore, sessionStore, cookieJar, jwglSession, { schoolChanges.value }) { epaySession }
    }

    // ---------------- 本地库（宿舍用电 / 校园卡） ----------------

    /** 手写 SQLite（见 AppDatabase 注释：本轮不用 Room+KSP） */
    val appDatabase: AppDatabase by lazy { AppDatabase(appContext) }

    // ---------------- aTrust + epay（校园卡 / 宿舍电费真实数据） ----------------

    private val epaySessionStore by lazy { EpaySessionStore(appContext, sessionStore) { appDatabase } }
    internal fun readElectricityRoom() = epaySessionStore.readRoomNo()
    internal val electricityRoom: String get() = epaySessionStore.roomNo

    /**
     * aTrust/epay 专用 cookie 表（手写，不走 OkHttp CookieJar）：
     * 这条链路的 cookie 是 host-only，OkHttp 持久化会丢 domain；手写表与 node/requests 行为一致。
     */
    private val manualCookieStore by lazy { ManualCookieStore(epaySessionStore, sessionStore) }

    // 手动 Cookie 逐跳接收 verify 的 Set-Cookie，不继承门户的登录代次。
    private val atrustHttpClient by lazy { buildATrustClient(manualCookieStore) }

    /** CAS 回调要抓 Location，不能跟随 302 */
    private val atrustNoRedirectHttpClient by lazy {
        atrustHttpClient.newBuilder().followRedirects(false).build()
    }

    private val atrustClient by lazy {
        ATrustClient(atrustHttpClient, atrustNoRedirectHttpClient, casClient)
    }

    private val epayClient by lazy { EpayClient(atrustHttpClient, casClient) }

    private val epaySession: EpaySession by lazy {
        EpaySession(atrustClient, epayClient, epaySessionStore, manualCookieStore) { sessionStore.loginName }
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

    internal val electricityRenewal by lazy {
        ElectricityTokenRenewal(sessionStore, elecTokenStore, elecWxClient) { ImportedElectricityRuntime(appContext) }
    }

    private val electricityReaders by lazy {
        AccountServices(sessionStore.accounts, modules, Builtin.Electricity, ElectricityRegistration.reader.offer) { check ->
            assembleModules(listOf(
                ElectricityRegistration.reader.module,
                provider(ElectricityCapabilities.local) {
                    LocalMeterReadings(sessionStore, { appDatabase }, { electricityRoom }, check)
                },
                provider(ElectricityCapabilities.source) {
                    // Reminders and widgets can resolve this graph without setting up online clients.
                    ElectricitySource { room, localOnly ->
                        check()
                        electricityRepository.source(check).open(room, localOnly)
                    }
                },
            ))
        }
    }

    internal val electricity: AccountServices<ElectricityService>.Binding get() = electricityReaders.current()

    internal val electricityRepository: ElectricityRepository by lazy {
        ElectricityRepository(
            services = { electricity },
            modules = modules,
            db = appDatabase,
            elecApiDataSource = elecApiDataSource,
            epayDataSource = electricityDataSource,
            sessionStore = sessionStore,
            epaySession = epaySession,
            tokenStore = elecTokenStore,
            historyStore = historySyncStore,
            renewToken = { owner, generation, operation ->
                val job = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
                electricityRenewal.renewToken(owner, generation, operation, stopped = { job?.isActive == false })
            },
        ) { sessionManager }
    }

    private val cardReaders by lazy {
        AccountServices(sessionStore.accounts, modules, Builtin.Card, CardRegistration.reader.offer) { check ->
            assembleModules(listOf(
                CardRegistration.reader.module,
                provider(CardCapabilities.ledger) {
                    check()
                    CardRepository(appDatabase, { cardDataSource }, sessionStore, historySyncStore, modules = modules) { sessionManager }
                },
            ))
        }
    }

    internal val card: AccountServices<CardService>.Binding get() = cardReaders.current()
}
