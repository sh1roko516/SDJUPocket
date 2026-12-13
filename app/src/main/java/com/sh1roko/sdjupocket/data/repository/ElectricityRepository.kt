package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.local.ElecTokenStore
import com.sh1roko.sdjupocket.data.local.HistorySyncStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.model.Account
import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.ElectricityHistory
import com.sh1roko.sdjupocket.data.model.ElectricityPayload
import com.sh1roko.sdjupocket.data.remote.elec.ElecApiDataSource
import com.sh1roko.sdjupocket.data.remote.elec.ElecWxClient
import com.sh1roko.sdjupocket.data.remote.energy.ElectricityDataSource
import com.sh1roko.sdjupocket.data.remote.epay.EpaySession
import com.sh1roko.sdjupocket.data.runtime.ImportedElectricityRuntime
import com.sh1roko.sdjupocket.data.runtime.RuntimeResult
import com.sh1roko.sdjupocket.data.session.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth

/**
 * 宿舍用电仓库（M9b）：
 * - 主数据源：电机一卡通 小程序接口（token 由 LSPosed 模块桥接，见 [ElecApiDataSource]）；
 * - 回落：aTrust + epay 电费接口（部分房间未接入电控系统时无数据）；
 * - 本地 SQLite 缓存（elec_reading）保留 2026-09-01 起的历史，优先保证离线可见。
 *
 * 接口每次只返回最近几个月；更早的月份在拿到令牌后由 [scheduleHistoryBackfill] 在后台逐月补齐，
 * 页面通过 [historyUpdates] 得知有新数据后重新读本地库。
 */
class ElectricityRepository(
    private val db: AppDatabase,
    private val elecApiDataSource: ElecApiDataSource,
    private val epayDataSource: ElectricityDataSource,
    private val sessionStore: SessionStore,
    private val epaySession: EpaySession,
    private val tokenStore: ElecTokenStore,
    private val wxClient: ElecWxClient,
    private val historyStore: HistorySyncStore,
    private val runtimeFactory: () -> ImportedElectricityRuntime,
    private val sessionProvider: () -> SessionManager,
) {
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private data class RefreshKey(val account: String, val room: String, val force: Boolean, val generation: Long)
    private val inFlight = mutableMapOf<RefreshKey, Deferred<ElectricityData>>()
    private val renewalMutex = Mutex()

    /** 宿舍房间号（设置项，空串表示未填写） */
    val roomNo: String get() = epaySession.roomNo

    fun saveRoomNo(value: String) = synchronized(this) {
        if (roomNo != value) historyJob?.cancel()
        epaySession.saveRoomNo(value)
    }

    /** 数据来源：电机一卡通 / epay 备用 / 仅本地缓存 */
    enum class Source { NONE, ELEC_API, EPAY }

    /** 后台补全历史的状态 */
    data class HistoryState(val backfilling: Boolean = false)

    private val _historyState = MutableStateFlow(HistoryState())
    val historyState: StateFlow<HistoryState> = _historyState.asStateFlow()

    /** 每补进一批历史数据就加一；页面据此重新读本地库 */
    private val _historyUpdates = MutableStateFlow(0L)
    val historyUpdates: StateFlow<Long> = _historyUpdates.asStateFlow()
    private var historyJob: Job? = null
    private var historyKey: String? = null

    data class ElectricityData(
        val available: Boolean = false,
        val roomId: String = "",
        val remainingKwh: Double = 0.0,
        /** 按历史每日用量估算还能用几天，最近记录的权重略高。 */
        val estimatedDays: Double? = null,
        val yesterdayUsage: Double? = null,
        val yesterdayCost: Double? = null,
        val todayUsage: Double? = null,
        /** 全部历史：日期（yyyy-MM-dd）-> 当日用电量，只含有数据的日期 */
        val usageByDate: Map<String, Double> = emptyMap(),
        /** 最早一条有用电量的日期 */
        val earliestDate: String = "",
        /** 全部历史的剩余电量（有余额的日期各一个点，按日期升序） */
        val balanceSeries: List<BalanceSnapshot> = emptyList(),
        val updatedAt: String = "",
        val message: String? = null,
        val pricePerKwh: Double = DEFAULT_PRICE_PER_KWH,
        /** 本次数据来自哪里 */
        val source: Source = Source.NONE,
        /** LSPosed 模块心跳（5 分钟内） */
        val moduleActive: Boolean = false,
        val tokenStatus: ElecTokenStore.TokenStatus = ElecTokenStore.TokenStatus.MISSING,
        /** 当前 token 剩余有效期（毫秒，<=0 表示无有效 token） */
        val tokenExpiresInMillis: Long = 0L,
        /** 电机一卡通 数据源的错误（与 epay 的错误分开，便于 UI 提示） */
        val elecError: String? = null,
    )

    /**
     * @param localOnly true 时只读本地 SQLite（毫秒级），用于页面秒开；
     *   调用方随后应再调用一次 [load] 做后台刷新。
     */
    suspend fun load(
        forceRefresh: Boolean = false,
        localOnly: Boolean = false,
    ): ElectricityData {
        val generation = sessionStore.generation
        if (localOnly) return loadInternal(forceRefresh, true, generation)
        val key = RefreshKey(sessionStore.loginName, epaySession.roomNo, forceRefresh, generation)
        val request = synchronized(inFlight) {
            inFlight[key] ?: refreshScope.async(start = CoroutineStart.LAZY) {
                loadInternal(forceRefresh, false, generation)
            }.also { created ->
                inFlight[key] = created
                created.invokeOnCompletion {
                    synchronized(inFlight) {
                        if (inFlight[key] === created) inFlight.remove(key)
                    }
                }
                created.start()
            }
        }
        return request.await()
    }

    private suspend fun loadInternal(forceRefresh: Boolean, localOnly: Boolean, generation: Long): ElectricityData = withContext(Dispatchers.IO) {
        val account = resolveAccount()
            ?: return@withContext ElectricityData(message = "未登录，无法读取用电数据")
        val roomNo = epaySession.roomNo
        val moduleActive = tokenStore.isModuleActive()
        var tokenStatus = tokenStore.tokenStatus()
        val canRenew = tokenStore.authorizedAccount == account.studentNo
        if (!localOnly && roomNo.isNotBlank() && canRenew && tokenStatus != ElecTokenStore.TokenStatus.VALID) {
            renewToken(account.studentNo, generation)
            tokenStatus = tokenStore.tokenStatus()
        }
        val tokenExpiresIn = if (tokenStatus == ElecTokenStore.TokenStatus.VALID) {
            tokenStore.expiresAt - System.currentTimeMillis()
        } else {
            0L
        }
        var remoteError: String? = null
        var elecError: String? = null
        var source = Source.NONE
        val hasLocal = db.latestElecReading(account.id, roomNo, ElectricityHistory.today().toString()) != null
        // 有 token 时每次都尝试刷新（token 2h 有效，数据要跟手）；无 token 时首次/手动刷新才拉 epay
        val shouldFetch = !localOnly &&
            (forceRefresh || !hasLocal || canRenew || tokenStatus == ElecTokenStore.TokenStatus.VALID)
        if (shouldFetch) {
            var query: ElecApiDataSource.Query? = null
            var payload: ElectricityPayload? = null
            if (tokenStatus == ElecTokenStore.TokenStatus.VALID && roomNo.isNotBlank()) {
                val apiResult = runCatching { elecApiDataSource.query(account) }
                query = apiResult.getOrNull()
                payload = query?.payload
                elecError = friendlyElecError(apiResult.exceptionOrNull())
            }
            if (payload != null) {
                source = Source.ELEC_API
            } else {
                // 回落 aTrust + epay 电费（部分房间返回 retcode=0 无电量，会抛友好异常）
                runCatching { sessionProvider().ensure(SessionManager.Scope.EPAY) }
                val epayResult = runCatching { epayDataSource.fetch(account) }
                val epayPayload = epayResult.getOrNull()
                if (epayPayload != null && epayPayload.readings.isNotEmpty()) {
                    payload = epayPayload
                    source = Source.EPAY
                } else {
                    remoteError = ErrorMessages.friendly(epayResult.exceptionOrNull())
                }
            }
            if (payload != null && sessionStore.generation == generation && sessionStore.loginName == account.studentNo &&
                epaySession.roomNo == roomNo && payload.roomId == roomNo) {
                db.upsertElecReadings(account.id, payload.readings)
                if (query != null) scheduleHistoryBackfill(account, roomNo, generation, query)
            }
        }

        if (sessionStore.generation != generation || sessionStore.loginName != account.studentNo || epaySession.roomNo != roomNo) {
            return@withContext ElectricityData(message = "账号或房间已更改，请刷新")
        }

        val today = ElectricityHistory.today()
        val readings = db.elecReadings(account.id, roomNo, ElectricityHistory.firstDateKey, today.toString())
        val latest = readings.lastOrNull { it.balance != null }
        val state = ModuleState(moduleActive, tokenStatus, tokenExpiresIn, elecError)
        if (latest == null || readings.isEmpty()) {
            return@withContext ElectricityData(
                roomId = roomNo,
                message = emptyMessage(roomNo, state, remoteError),
                source = source,
                moduleActive = moduleActive,
                tokenStatus = tokenStatus,
                tokenExpiresInMillis = tokenExpiresIn,
                elecError = elecError,
            )
        }

        // usage = -1 表示数据源只给了余额，用相邻两天余额差反推当日用量
        val usageByDate = effectiveUsages(readings)
        val yesterday = today.minusDays(1).toString()
        val yesterdayUsage = usageByDate[yesterday]
        val todayUsage = usageByDate[today.toString()]
        val latestBalance = latest.balance ?: return@withContext ElectricityData(message = "暂无余额数据")
        val estimatedDays = estimateElectricityDays(latestBalance, usageByDate, today)

        ElectricityData(
            available = true,
            roomId = latest.roomId,
            remainingKwh = latestBalance,
            estimatedDays = estimatedDays,
            yesterdayUsage = yesterdayUsage,
            yesterdayCost = yesterdayUsage?.times(DEFAULT_PRICE_PER_KWH),
            todayUsage = todayUsage,
            usageByDate = usageByDate,
            earliestDate = usageByDate.keys.minOrNull().orEmpty(),
            // 余额（剩余电量）曲线直接用每日读数的 balance：接口可信时每天一条；
            // 数据源只给余额（usage = -1）时同样带 balance，所以不需要再合并 balance_snapshot。
            balanceSeries = readings.mapNotNull { reading ->
                reading.balance?.let { BalanceSnapshot(reading.date, it) }
            }.sortedBy { it.date },
            updatedAt = latest.date,
            message = if (source != Source.NONE) null else availableMessage(state, remoteError, latest.date),
            source = source,
            moduleActive = moduleActive,
            tokenStatus = tokenStatus,
            tokenExpiresInMillis = tokenExpiresIn,
            elecError = elecError,
        )
    }

    /**
     * 拿到令牌后，在后台把更早月份的历史补齐。同账号同房间只跑一个任务，换账号或房间时取消旧任务。
     * 写入带着发起时的账号和房间，进度按同一组键保存，不会串到别的归属上。
     */
    private fun scheduleHistoryBackfill(account: Account, roomNo: String, generation: Long, query: ElecApiDataSource.Query) {
        val key = account.studentNo + "|" + roomNo + "|" + generation
        synchronized(this) {
            if (sessionStore.generation != generation || sessionStore.loginName != account.studentNo || epaySession.roomNo != roomNo) return
            if (historyKey == key && historyJob?.isActive == true) return
            historyJob?.cancel()
            val job = refreshScope.launch(start = CoroutineStart.LAZY) {
                val self = currentCoroutineContext()[Job]
                try {
                    _historyState.value = HistoryState(backfilling = true)
                    backfillHistory(account, roomNo, generation, query)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // 进度已保存；网络或令牌问题留到下次有令牌时继续。
                } finally {
                    synchronized(this@ElectricityRepository) {
                        // 被新的任务顶替时不碰状态，由新任务负责
                        if (historyJob === self) {
                            historyJob = null
                            historyKey = null
                            _historyState.value = HistoryState(backfilling = false)
                        }
                    }
                }
            }
            historyKey = key
            historyJob = job
            job.start()
        }
    }

    private suspend fun backfillHistory(account: Account, roomNo: String, generation: Long, query: ElecApiDataSource.Query) {
        val context = currentCoroutineContext()
        fun checkActiveRoom() {
            context.ensureActive()
            if (sessionStore.generation != generation || sessionStore.loginName != account.studentNo || epaySession.roomNo != roomNo) {
                throw CancellationException("账号或房间已更改")
            }
        }
        val backfill = ElecHistoryBackfill(
            today = ElectricityHistory::today,
            loadCursor = {
                historyStore.elecCursor(account.studentNo, roomNo)?.let {
                    ElecHistoryCursor(YearMonth.parse(it.nextMonth), it.emptyStreak, it.errors, it.done)
                }
            },
            saveCursor = {
                checkActiveRoom()
                historyStore.saveElecCursor(
                    account.studentNo,
                    roomNo,
                    HistorySyncStore.ElecCursor(it.nextMonth.toString(), it.emptyStreak, it.errors, it.done),
                )
            },
            fetchMonth = { month ->
                checkActiveRoom()
                query.fetchMonth(month)
            },
        )
        backfill.run { _, readings ->
            checkActiveRoom()
            db.upsertElecReadings(account.id, readings)
            _historyUpdates.value++
        }
    }

    private suspend fun renewToken(account: String, sessionGeneration: Long) = renewalMutex.withLock {
        if (tokenStore.tokenStatus() == ElecTokenStore.TokenStatus.VALID ||
            tokenStore.authorizedAccount != account || sessionStore.generation != sessionGeneration ||
            sessionStore.loginName != account) return@withLock

        val tokenGeneration = tokenStore.generation()
        val runtime = runtimeFactory()
        try {
            if (runtime.initialize() !is RuntimeResult.Success) return@withLock
            // Keep the WeAppDev session warm before asking it for a fresh login code;
            // without this sweep the stored session can expire between app launches.
            runtime.renewSession()
            val code = (runtime.requestCode() as? RuntimeResult.Success)?.value ?: return@withLock
            val auth = wxClient.exchangeCode(code)
            if (wxClient.accountStudentNo(auth.token) != account ||
                sessionStore.generation != sessionGeneration || sessionStore.loginName != account ||
                tokenStore.authorizedAccount != account) return@withLock
            tokenStore.saveAuthorizedToken(auth.token, auth.expiresAtMillis, account, tokenGeneration)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // 保持缓存和备用来源可用，用户可在配置页重新登录。
        } finally {
            runCatching { runtime.close() }
        }
    }

    private data class ModuleState(
        val moduleActive: Boolean,
        val tokenStatus: ElecTokenStore.TokenStatus,
        val tokenExpiresIn: Long,
        val elecError: String?,
    )

    /** 电机一卡通 异常 -> 一句可展示的提示（原始响应体只进 debug trace） */
    private fun friendlyElecError(error: Throwable?): String? {
        if (error == null) return null
        val message = error.message ?: error.javaClass.simpleName
        return when {
            message.contains("HTTP 401") || message.contains("HTTP 403") ->
                "令牌无效或已过期，请在微信打开 电机一卡通 获取新令牌"

            message.contains("未返回剩余电量") -> message
            else -> ErrorMessages.friendly(error) ?: message
        }
    }

    /** 没有可用数据时的文案：优先解释为什么拿不到（房间号/模块/令牌），再展示具体错误 */
    private fun emptyMessage(
        roomNo: String,
        state: ModuleState,
        remoteError: String?,
    ): String {
        if (roomNo.isBlank()) return "请在配置中填写宿舍房间号"
        if (state.tokenStatus == ElecTokenStore.TokenStatus.EXPIRED) {
            return "用电登录已过期，请在配置中重新登录"
        }
        if (!state.moduleActive) {
            return state.elecError ?: remoteError ?: "请在配置中登录用电服务，或使用微信查看"
        }
        if (state.tokenStatus == ElecTokenStore.TokenStatus.MISSING) {
            return "还没有收到电费令牌；在微信打开「电机一卡通」小程序后可自动获取"
        }
        return state.elecError ?: remoteError ?: "暂无用电数据，点右上角刷新试试"
    }

    /** 有缓存数据时的补充说明（模块/令牌状态、备用数据源） */
    private fun availableMessage(
        state: ModuleState,
        remoteError: String?,
        updatedAt: String,
    ): String? {
        val suffix = if (updatedAt.isNotBlank()) "（数据更新于 $updatedAt）" else ""
        if (state.tokenStatus == ElecTokenStore.TokenStatus.EXPIRED) {
            return "用电登录已过期，当前为本地缓存$suffix；请在配置中重新登录"
        }
        if (!state.moduleActive && state.tokenStatus == ElecTokenStore.TokenStatus.MISSING) {
            return "当前为本地缓存$suffix；请在配置中登录用电服务"
        }
        return remoteError?.let { it + suffix }
    }

    /** 调试用：清空本地库（验证空态/重置示例） */
    suspend fun clearLocalData() = withContext(Dispatchers.IO) { db.clearAll() }

    /** 调试用：写入示例数据（仅 debug 页面按钮调用） */
    suspend fun seedSampleData(): Int = withContext(Dispatchers.IO) {
        val account = resolveAccount() ?: return@withContext 0
        com.sh1roko.sdjupocket.data.local.db.SampleDataSeeder.seed(db, account.id)
    }

    private fun resolveAccount(): Account? {
        val studentNo = sessionStore.loginName
        if (studentNo.isBlank()) return null
        val name = sessionStore.userName
        val id = db.upsertAccount(studentNo, name)
        if (id < 0L) return null
        return db.findAccount(studentNo) ?: Account(id, studentNo, name)
    }

    /** 相邻两天余额差 = 前一日用量；数据源显式给 usage(>=0) 时优先用显式值 */
    private fun effectiveUsages(readings: List<ElecReading>): Map<String, Double> {
        val sorted = readings.sortedBy { it.date }
        val result = LinkedHashMap<String, Double>(sorted.size)
        var previous: ElecReading? = null
        for (reading in sorted) {
            val explicit = reading.usage
            val usage = if (explicit >= 0.0) {
                explicit
            } else {
                val prev = previous
                val previousBalance = prev?.balance
                val currentBalance = reading.balance
                if (prev != null && previousBalance != null && currentBalance != null &&
                    LocalDate.parse(prev.date).plusDays(1).toString() == reading.date &&
                    previousBalance >= currentBalance) previousBalance - currentBalance else null
            }
            if (usage != null) result[reading.date] = usage
            previous = reading
        }
        return result
    }

    companion object {
        /** 电价（元/度）。TODO：后续从设置页读取（SettingsStore 由 more-settings 负责） */
        const val DEFAULT_PRICE_PER_KWH = 0.6

    }
}
