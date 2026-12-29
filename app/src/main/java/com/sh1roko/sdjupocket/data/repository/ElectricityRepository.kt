package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.contracts.electricity.ElectricityOrigin
import com.sh1roko.sdjupocket.contracts.electricity.ElectricityQuery
import com.sh1roko.sdjupocket.contracts.electricity.ElectricityService
import com.sh1roko.sdjupocket.contracts.electricity.ElectricitySource
import com.sh1roko.sdjupocket.contracts.electricity.ElectricityUpdate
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
import com.sh1roko.sdjupocket.data.remote.energy.ElectricityDataSource
import com.sh1roko.sdjupocket.data.remote.epay.EpaySession
import com.sh1roko.sdjupocket.data.session.AccountOperation
import com.sh1roko.sdjupocket.data.session.SessionManager
import com.sh1roko.sdjupocket.data.session.startFor
import com.sh1roko.sdjupocket.di.AccountServices
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import kotlin.coroutines.CoroutineContext

/** Host side of the room service. The feature owns source selection and consumption calculations.
 * The repository owns the login, room revision, credentials, guarded SQLite writes and background jobs. */
class ElectricityRepository internal constructor(
    private val db: AppDatabase,
    private val elecApiDataSource: ElecApiDataSource,
    private val epayDataSource: ElectricityDataSource,
    private val sessionStore: SessionStore,
    private val epaySession: EpaySession,
    private val tokenStore: ElecTokenStore,
    private val historyStore: HistorySyncStore,
    private val renewToken: suspend (String, Long, AccountOperation) -> Unit,
    private val services: () -> AccountServices<ElectricityService>.Binding,
    private val modules: ModuleStore,
    private val sessionProvider: () -> SessionManager,
) {
    private data class Room(val number: String, val revision: Long)
    private data class RefreshKey(
        val binding: AccountServices<ElectricityService>.Binding,
        val room: Room,
        val force: Boolean,
    )

    @Volatile private var roomRevision = 0L
    private val inFlight = mutableMapOf<RefreshKey, Deferred<ElectricityData>>()

    /** 宿舍房间号（设置项，空串表示未填写） */
    val roomNo: String get() = epaySession.roomNo
    internal fun readRoomNo() = epaySession.readRoomNo()

    // Backup restore is a host operation. On-screen edits must also belong to the live view.
    internal fun saveRoomNo(
        value: String, expectedGeneration: Long, expectedRoom: String, editor: ModuleStore.Admission? = null,
    ): Boolean {
        val retired = synchronized(sessionStore) {
            if (expectedGeneration != sessionStore.generation || sessionStore.loginName.isBlank()) return false
            if (expectedRoom != roomNo) return false
            val previous = roomRevision
            val changed = roomNo != value.trim()
            val persist = {
                epaySession.saveRoomNo(value, expectedGeneration).also { if (it && changed) roomRevision++ }
            }
            if (!(editor?.commit(persist) ?: persist())) return false
            if (!changed) return true
            previous
        }
        // Do not cancel inside the room write or touch a request for the new selection.
        val history = synchronized(this) { historyJob?.takeIf { historyKey?.second?.revision == retired } }
        history?.cancel()
        val pending = synchronized(inFlight) {
            inFlight.filterKeys { it.room.revision == retired }.values.toList()
        }
        pending.forEach { it.cancel() }
        return true
    }

    private fun checkRoom(room: Room) {
        if (room.revision != roomRevision || room.number != roomNo) throw CancellationException("房间已更改")
    }

    /** 数据来源：电机一卡通 / epay 备用 / 仅本地缓存 */
    enum class Source { NONE, ELEC_API, EPAY }

    /** 后台补全历史的状态 */
    data class HistoryState(val backfilling: Boolean = false)

    private val _historyState = MutableStateFlow(HistoryState())
    val historyState: StateFlow<HistoryState> = _historyState.asStateFlow()

    /** 每补进一批历史数据就加一；页面据此重新读本地库 */
    val historyUpdates: StateFlow<Long> get() = db.meterChanges
    @Volatile private var historyJob: Job? = null
    private var historyKey: Pair<Long, Room>? = null

    data class ElectricityData(
        internal val revision: Long = 0L,
        internal val asOf: LocalDate? = null,
        val available: Boolean = false,
        val roomId: String = "",
        val remainingKwh: Double = 0.0,
        /** 按历史每日用量估算还能用几天，最近记录的权重略高。 */
        val estimatedDays: Double? = null,
        val yesterdayUsage: Double? = null,
        val yesterdayCost: Double? = null,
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
        val operation = AccountOperation(sessionStore.accounts, modules, Builtin.Electricity)
        val generation = operation.generation
        val context = currentCoroutineContext()
        operation.check(context)
        val binding = services()
        val room = withContext(Dispatchers.IO) { Room(readRoomNo(), roomRevision) }
        operation.check(context)
        checkRoom(room)
        val key = RefreshKey(binding, room, forceRefresh)
        if (localOnly) return loadInternal(key, true).also {
            operation.check(context)
            checkRoom(room)
        }
        val scope = sessionStore.accounts.scope(generation)
        val request = synchronized(inFlight) {
            checkRoom(room)
            // An automatic read may join a forced read. Upgrade an automatic cache hit
            // only after it finishes, so an older request can never overwrite a newer one.
            val forced = inFlight[key.copy(force = true)]?.takeUnless { it.isCancelled }
            val automatic = inFlight[key.copy(force = false)]?.takeUnless { it.isCancelled }
            forced ?: automatic?.takeUnless { forceRefresh } ?: scope.async(start = CoroutineStart.LAZY) {
                val previous = automatic?.await()
                checkRoom(room)
                if (previous != null && previous.source != Source.NONE) previous else loadInternal(key, false)
            }.also { created ->
                inFlight[key] = created
                created.invokeOnCompletion {
                    synchronized(inFlight) {
                        if (inFlight[key] === created) inFlight.remove(key)
                    }
                }
                created.startFor(modules, Builtin.Electricity)
            }
        }
        return request.await().also {
            operation.check(context)
            checkRoom(room)
        }
    }

    private suspend fun loadInternal(key: RefreshKey, localOnly: Boolean): ElectricityData = withContext(Dispatchers.IO) {
        val room = key.room
        val report = key.binding.read {
            checkRoom(room)
            load(room.number, key.force, localOnly)
        }
        checkRoom(room)
        if (report == null) return@withContext ElectricityData(
            message = if (localOnly) null else "未登录，无法读取用电数据",
        )
        val source = when (report.origin) {
            ElectricityOrigin.LOCAL -> Source.NONE
            ElectricityOrigin.METER -> Source.ELEC_API
            ElectricityOrigin.FALLBACK -> Source.EPAY
        }
        val status = tokenStore.tokenStatus()
        val state = ModuleState(
            tokenStore.isModuleActive(), status,
            if (status == ElecTokenStore.TokenStatus.VALID) tokenStore.expiresAt - System.currentTimeMillis() else 0L,
            report.meterError,
        )
        val latest = report.latest
        val message = when {
            latest == null -> emptyMessage(room.number, state, report.fallbackError)
            source == Source.NONE -> availableMessage(state, report.fallbackError, latest.date)
            else -> null
        }
        ElectricityData(
            revision = report.revision,
            asOf = report.asOf,
            available = latest != null,
            roomId = room.number,
            remainingKwh = latest?.balance ?: 0.0,
            estimatedDays = report.estimatedDays,
            yesterdayUsage = report.yesterdayUsage,
            yesterdayCost = report.yesterdayUsage?.times(DEFAULT_PRICE_PER_KWH),
            usageByDate = report.usageByDate,
            earliestDate = report.usageByDate.keys.firstOrNull().orEmpty(),
            balanceSeries = report.rows.mapNotNull { reading ->
                reading.balance?.let { BalanceSnapshot(reading.date, it) }
            },
            updatedAt = latest?.date.orEmpty(),
            message = message,
            source = source,
            moduleActive = state.moduleActive,
            tokenStatus = status,
            tokenExpiresInMillis = state.tokenExpiresIn,
            elecError = report.meterError,
        )
    }

    internal fun source(checkCurrent: () -> Unit) = ElectricitySource { selected, localOnly ->
        withContext(Dispatchers.IO) {
            val room = Room(selected, roomRevision)
            val operation = AccountOperation(sessionStore.accounts, modules, Builtin.Electricity)
            fun check() {
                checkCurrent()
                operation.check(coroutineContext)
                checkRoom(room)
            }
            check()
            val account = if (localOnly) db.findAccount(sessionStore.loginName)
                else operation.commit(coroutineContext) { resolveAccount() }
            check()
            if (account == null) return@withContext null
            val online = !localOnly && selected.isNotBlank()
            val authorized = online && tokenStore.authorizedAccount == account.studentNo
            if (authorized && tokenStore.tokenStatus() != ElecTokenStore.TokenStatus.VALID) {
                check()
                renewToken(account.studentNo, operation.generation, operation)
                check()
            }
            RoomQuery(
                room, account, operation, checkCurrent, authorized,
                online && tokenStore.tokenStatus() == ElecTokenStore.TokenStatus.VALID, online,
            )
        }
    }

    private inner class RoomQuery(
        private val room: Room,
        private val account: Account,
        private val operation: AccountOperation,
        private val checkCurrent: () -> Unit,
        override val preferLive: Boolean,
        override val meterAvailable: Boolean,
        private val online: Boolean,
    ) : ElectricityQuery {
        override val revision get() = historyUpdates.value

        private fun guard(context: CoroutineContext) {
            operation.check(context)
            checkCurrent()
            checkRoom(room)
        }

        override suspend fun readings(today: LocalDate): List<ElecReading> = withContext(Dispatchers.IO) {
            guard(coroutineContext)
            db.elecReadings(account.id, room.number, ElectricityHistory.firstDateKey, today.toString())
                .also { guard(coroutineContext) }
        }

        override suspend fun updateMeter(): ElectricityUpdate = withContext(Dispatchers.IO) {
            guard(coroutineContext)
            check(meterAvailable)
            val query = try {
                elecApiDataSource.query(account, room.number) { guard(coroutineContext) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                guard(coroutineContext)
                return@withContext ElectricityUpdate.Failed(friendlyElecError(failure))
            } ?: return@withContext ElectricityUpdate.Failed(null)
            store(query.payload, coroutineContext)
            scheduleHistoryBackfill(account, room, operation, coroutineContext, query)
            ElectricityUpdate.Saved
        }

        override suspend fun updateFallback(cached: Boolean): ElectricityUpdate = withContext(Dispatchers.IO) {
            guard(coroutineContext)
            check(online)
            val payload = try {
                sessionProvider().run(SessionManager.Scope.EPAY, operation.generation) {
                    guard(coroutineContext)
                    epayDataSource.fetch(account)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                guard(coroutineContext)
                return@withContext ElectricityUpdate.Failed(ErrorMessages.friendly(failure, cached))
            }
            if (payload == null || payload.readings.isEmpty()) return@withContext ElectricityUpdate.Failed(null)
            store(payload, coroutineContext)
            ElectricityUpdate.Saved
        }

        private fun store(payload: ElectricityPayload, context: CoroutineContext) {
            guard(context)
            require(payload.roomId == room.number && payload.readings.all { it.roomId == room.number }) {
                "用电数据房间不匹配"
            }
            commitRoom(operation, room, context) {
                if (db.upsertElecReadings(account.id, payload.readings) > 0) db.readingsChanged()
            }
        }
    }

    /**
     * 拿到令牌后，在后台把更早月份的历史补齐。同账号同房间只跑一个任务，换账号或房间时取消旧任务。
     * 写入带着发起时的账号和房间，进度按同一组键保存，不会串到别的归属上。
     */
    private fun scheduleHistoryBackfill(
        account: Account, room: Room, operation: AccountOperation, context: CoroutineContext, query: ElecApiDataSource.Query,
    ) {
        val generation = operation.generation
        val key = generation to room
        val scope = sessionStore.accounts.scope(generation)
        operation.check(context)
        val job = synchronized(this) {
            checkRoom(room)
            if (historyKey == key && historyJob?.isActive == true) return
            historyJob?.cancel()
            val next = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    operation.check(coroutineContext)
                    checkRoom(room)
                    backfillHistory(account, room, operation, query)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // 进度已保存，网络或令牌问题留到下次有令牌时继续。
                }
            }
            historyKey = key
            historyJob = next
            _historyState.value = HistoryState(backfilling = true)
            // A lazy job may be cancelled before the first statement in its body.
            next.invokeOnCompletion {
                synchronized(this@ElectricityRepository) {
                    if (historyJob === next) {
                        historyJob = null
                        historyKey = null
                        _historyState.value = HistoryState(backfilling = false)
                    }
                }
            }
            next
        }
        job.startFor(modules, Builtin.Electricity)
    }

    private fun commitRoom(operation: AccountOperation, room: Room, context: CoroutineContext, write: () -> Unit) {
        operation.commit(context) {
            checkRoom(room)
            write()
        }
    }

    private suspend fun backfillHistory(
        account: Account, room: Room, operation: AccountOperation, query: ElecApiDataSource.Query,
    ) {
        val roomNo = room.number
        val context = currentCoroutineContext()
        fun checkActiveRoom() {
            operation.check(context)
            checkRoom(room)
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
                commitRoom(operation, room, context) {
                    historyStore.saveElecCursor(
                        account.studentNo,
                        roomNo,
                        HistorySyncStore.ElecCursor(it.nextMonth.toString(), it.emptyStreak, it.errors, it.done),
                    )
                }
            },
            fetchMonth = { month ->
                checkActiveRoom()
                query.fetchMonth(month, ::checkActiveRoom)
            },
        )
        backfill.run { _, readings ->
            checkActiveRoom()
            commitRoom(operation, room, context) {
                if (db.upsertElecReadings(account.id, readings) > 0) db.readingsChanged()
            }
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
                "用电登录已失效，请在「登录信息 → 微信小程序账号」重新登录"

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
            return "用电登录已过期，请在「登录信息 → 微信小程序账号」重新登录"
        }
        if (!state.moduleActive) {
            return state.elecError ?: remoteError ?: "请在「登录信息 → 微信小程序账号」登录，或使用微信查看"
        }
        if (state.tokenStatus == ElecTokenStore.TokenStatus.MISSING) {
            return "尚未获得用电授权，请在「登录信息 → 微信小程序账号」登录"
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
            return "用电登录已过期，当前为本地缓存$suffix，请在「登录信息 → 微信小程序账号」重新登录"
        }
        if (!state.moduleActive && state.tokenStatus == ElecTokenStore.TokenStatus.MISSING) {
            return "当前为本地缓存$suffix，请在「登录信息 → 微信小程序账号」登录"
        }
        return remoteError?.let { it + suffix }
    }

    private fun resolveAccount(): Account? {
        val studentNo = sessionStore.loginName
        if (studentNo.isBlank()) return null
        val name = sessionStore.userName
        val id = db.upsertAccount(studentNo, name)
        if (id < 0L) return null
        return Account(id, studentNo, name)
    }

    companion object {
        /** 电价（元/度）。TODO：后续从设置页读取（SettingsStore 由 more-settings 负责） */
        const val DEFAULT_PRICE_PER_KWH = 0.6

    }
}
