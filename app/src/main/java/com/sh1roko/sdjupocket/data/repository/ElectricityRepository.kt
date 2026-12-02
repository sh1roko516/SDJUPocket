package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.local.ElecTokenStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.model.Account
import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.ElectricityPayload
import com.sh1roko.sdjupocket.data.remote.elec.ElecApiDataSource
import com.sh1roko.sdjupocket.data.remote.elec.ElecWxClient
import com.sh1roko.sdjupocket.data.remote.energy.ElectricityDataSource
import com.sh1roko.sdjupocket.data.remote.epay.EpaySession
import com.sh1roko.sdjupocket.data.runtime.ImportedElectricityRuntime
import com.sh1roko.sdjupocket.data.runtime.RuntimeResult
import com.sh1roko.sdjupocket.data.session.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 宿舍用电仓库（M9b）：
 * - 主数据源：电机一卡通 小程序接口（token 由 LSPosed 模块桥接，见 [ElecApiDataSource]）；
 * - 回落：aTrust + epay 电费接口（部分房间未接入电控系统时无数据）；
 * - 本地 SQLite 缓存（elec_reading / balance_snapshot）优先保证离线可见。
 */
class ElectricityRepository(
    private val db: AppDatabase,
    private val elecApiDataSource: ElecApiDataSource,
    private val epayDataSource: ElectricityDataSource,
    private val sessionStore: SessionStore,
    private val epaySession: EpaySession,
    private val tokenStore: ElecTokenStore,
    private val wxClient: ElecWxClient,
    private val runtimeFactory: () -> ImportedElectricityRuntime,
    private val sessionProvider: () -> SessionManager,
) {
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private data class RefreshKey(val account: String, val room: String, val force: Boolean, val generation: Long)
    private val inFlight = mutableMapOf<RefreshKey, Deferred<ElectricityData>>()
    private val renewalMutex = Mutex()

    /** 宿舍房间号（设置项，空串表示未填写） */
    val roomNo: String get() = epaySession.roomNo

    fun saveRoomNo(value: String) = epaySession.saveRoomNo(value)

    /** 数据来源：电机一卡通 / epay 备用 / 仅本地缓存 */
    enum class Source { NONE, ELEC_API, EPAY }

    data class BarPoint(val label: String, val value: Float)

    data class ElectricityData(
        val available: Boolean = false,
        val roomId: String = "",
        val remainingKwh: Double = 0.0,
        /** 按近 7 天平均用量估算还能用几天 */
        val estimatedDays: Double? = null,
        val yesterdayUsage: Double? = null,
        val yesterdayCost: Double? = null,
        val todayUsage: Double? = null,
        /** 日/周/月三档柱状图（数据在本地先算好，UI 直接切） */
        val dailySeries: List<BarPoint> = emptyList(),
        val weeklySeries: List<BarPoint> = emptyList(),
        val monthlySeries: List<BarPoint> = emptyList(),
        /** 当月热力图：dayOfMonth -> 用电量 */
        val monthHeatmap: Map<Int, Double> = emptyMap(),
        val heatmapMonthLabel: String = "",
        /** 近 90 天余额快照（UI 里按 7/30/90 过滤） */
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
        val hasLocal = db.latestElecReading(account.id, roomNo) != null
        // 有 token 时每次都尝试刷新（token 2h 有效，数据要跟手）；无 token 时首次/手动刷新才拉 epay
        val shouldFetch = !localOnly &&
            (forceRefresh || !hasLocal || canRenew || tokenStatus == ElecTokenStore.TokenStatus.VALID)
        if (shouldFetch) {
            var payload: ElectricityPayload? = null
            if (tokenStatus == ElecTokenStore.TokenStatus.VALID && roomNo.isNotBlank()) {
                val apiResult = runCatching { elecApiDataSource.fetch(account) }
                payload = apiResult.getOrNull()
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
            }
        }

        if (sessionStore.generation != generation || sessionStore.loginName != account.studentNo || epaySession.roomNo != roomNo) {
            return@withContext ElectricityData(message = "账号或房间已更改，请刷新")
        }

        val today = LocalDate.now()
        val readings = db.elecReadings(account.id, roomNo, today.minusDays(400).toString(), today.toString())
        val latest = db.latestElecReading(account.id, roomNo)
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
        val last7 = (0 until 7).mapNotNull { offset -> usageByDate[today.minusDays(offset.toLong()).toString()] }
        val avg7 = if (last7.isEmpty()) 0.0 else last7.average()
        val latestBalance = latest.balance ?: return@withContext ElectricityData(message = "暂无余额数据")
        val estimatedDays = if (avg7 > 0.0) latestBalance / avg7 else null

        ElectricityData(
            available = true,
            roomId = latest.roomId,
            remainingKwh = latestBalance,
            estimatedDays = estimatedDays,
            yesterdayUsage = yesterdayUsage,
            yesterdayCost = yesterdayUsage?.times(DEFAULT_PRICE_PER_KWH),
            todayUsage = todayUsage,
            dailySeries = buildDailySeries(usageByDate, today),
            weeklySeries = buildWeeklySeries(usageByDate, today),
            monthlySeries = buildMonthlySeries(usageByDate, today),
            monthHeatmap = buildHeatmap(usageByDate, today),
            heatmapMonthLabel = today.format(DateTimeFormatter.ofPattern("yyyy 年 M 月", Locale.CHINA)),
            // 余额（剩余电量）曲线直接用每日读数的 balance：elec_reading 每天一条，1/7/30/90 天都有数据；
            // balance_snapshot 只在数据源只给余额时才用（这里作为兜底合并）。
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

    private suspend fun renewToken(account: String, sessionGeneration: Long) = renewalMutex.withLock {
        if (tokenStore.tokenStatus() == ElecTokenStore.TokenStatus.VALID ||
            tokenStore.authorizedAccount != account || sessionStore.generation != sessionGeneration ||
            sessionStore.loginName != account) return@withLock

        val tokenGeneration = tokenStore.generation()
        val runtime = runtimeFactory()
        try {
            if (runtime.initialize() !is RuntimeResult.Success) return@withLock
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
                    java.time.LocalDate.parse(prev.date).plusDays(1).toString() == reading.date &&
                    previousBalance >= currentBalance) previousBalance - currentBalance else null
            }
            if (usage != null) result[reading.date] = usage
            previous = reading
        }
        return result
    }

    private fun buildDailySeries(usageByDate: Map<String, Double>, today: LocalDate): List<BarPoint> {
        val formatter = DateTimeFormatter.ofPattern("M/d")
        return (13 downTo 0).mapNotNull { offset ->
            val date = today.minusDays(offset.toLong())
            val usage = usageByDate[date.toString()] ?: return@mapNotNull null
            BarPoint(
                label = date.format(formatter),
                value = usage.toFloat(),
            )
        }
    }

    private fun buildWeeklySeries(usageByDate: Map<String, Double>, today: LocalDate): List<BarPoint> {
        val thisMonday = today.with(DayOfWeek.MONDAY)
        return (7 downTo 0).mapNotNull { weekOffset ->
            val monday = thisMonday.minusWeeks(weekOffset.toLong())
            var sum = 0.0
            val days = if (weekOffset == 0) today.dayOfWeek.value else 7
            for (day in 0 until days) {
                val key = monday.plusDays(day.toLong()).toString()
                sum += usageByDate[key] ?: return@mapNotNull null
            }
            BarPoint(label = monday.format(DateTimeFormatter.ofPattern("M/d")), value = sum.toFloat())
        }
    }

    private fun buildMonthlySeries(usageByDate: Map<String, Double>, today: LocalDate): List<BarPoint> {
        return (5 downTo 0).mapNotNull { monthOffset ->
            val month = today.minusMonths(monthOffset.toLong())
            val days = if (monthOffset == 0) today.dayOfMonth else month.lengthOfMonth()
            var sum = 0.0
            for (day in 1..days) {
                val key = month.withDayOfMonth(day).toString()
                sum += usageByDate[key] ?: return@mapNotNull null
            }
            BarPoint(label = month.format(DateTimeFormatter.ofPattern("M月")), value = sum.toFloat())
        }
    }

    private fun buildHeatmap(usageByDate: Map<String, Double>, today: LocalDate): Map<Int, Double> {
        val prefix = today.format(DateTimeFormatter.ofPattern("yyyy-MM"))
        return usageByDate.entries
            .filter { it.key.startsWith(prefix) }
            .associate { entry -> entry.key.takeLast(2).toInt() to entry.value }
    }

    companion object {
        /** 电价（元/度）。TODO：后续从设置页读取（SettingsStore 由 more-settings 负责） */
        const val DEFAULT_PRICE_PER_KWH = 0.6

    }
}
