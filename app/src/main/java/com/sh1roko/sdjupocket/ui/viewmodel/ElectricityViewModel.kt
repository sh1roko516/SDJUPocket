package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.local.CampusDataChanges
import com.sh1roko.sdjupocket.data.local.ElecTokenStore
import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.ElectricityHistory
import com.sh1roko.sdjupocket.data.remote.elec.ElecCredentialBus
import com.sh1roko.sdjupocket.data.repository.BarRange
import com.sh1roko.sdjupocket.data.repository.BalanceRange
import com.sh1roko.sdjupocket.data.repository.ElectricityCharts
import com.sh1roko.sdjupocket.data.repository.ElectricityRepository
import com.sh1roko.sdjupocket.data.repository.HeatmapWindow
import com.sh1roko.sdjupocket.data.repository.TrendWindow
import com.sh1roko.sdjupocket.di.ServiceLocator
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import com.sh1roko.sdjupocket.modules.Builtin

internal fun validatedRoomNumber(input: String): String? =
    input.trim().takeIf { value -> value.length == 6 && value.all { it in '0'..'9' } }

data class ElectricityUiState(
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val data: ElectricityRepository.ElectricityData = ElectricityRepository.ElectricityData(),
    val error: String? = null,
    /** 已保存的房间号 */
    val roomNo: String = "",
    /** LSPosed 模块心跳（5 分钟内） */
    val moduleActive: Boolean = false,
    val tokenStatus: ElecTokenStore.TokenStatus = ElecTokenStore.TokenStatus.MISSING,
    val tokenExpiresInMillis: Long = 0L,
    val source: ElectricityRepository.Source = ElectricityRepository.Source.NONE,
    val elecError: String? = null,
    /** 趋势图的档位、往前翻了几段（0 = 最近一段），以及当前这段的数据 */
    val barRange: BarRange = BarRange.Day,
    val barOffset: Int = 0,
    val trend: TrendWindow = TrendWindow(),
    /** 日历往前翻了几个月（0 = 当月） */
    val heatmapOffset: Int = 0,
    val heatmap: HeatmapWindow = HeatmapWindow(year = 0, month = 1),
    val balanceRange: BalanceRange = BalanceRange.D30,
    val balance: List<BalanceSnapshot> = emptyList(),
    /** 后台正在补全更早的历史数据 */
    val backfilling: Boolean = false,
    val chartDate: LocalDate? = null,
) {
    /** 翻页只更新对应图表。数据变更或跨日时重算三张图。 */
    fun withCharts(today: LocalDate = ElectricityHistory.today(), previous: ElectricityUiState? = null): ElectricityUiState {
        val reuse = previous?.takeIf { it.data === data && it.chartDate == today }
        return copy(
            chartDate = today,
            // 当天用量要到次日抄表才公布，不把尚未结束的今天计为缺失。
            trend = reuse?.takeIf { it.barRange == barRange && it.barOffset == barOffset }?.trend
                ?: ElectricityCharts.trend(data.usageByDate, barRange, barOffset, today.minusDays(1), data.earliestDate),
            heatmap = reuse?.takeIf { it.heatmapOffset == heatmapOffset }?.heatmap
                ?: ElectricityCharts.heatmap(data.usageByDate, heatmapOffset, today, data.earliestDate),
            balance = reuse?.takeIf { it.balanceRange == balanceRange }?.balance
                ?: ElectricityCharts.balance(data.balanceSeries, balanceRange, today),
        )
    }
}

/**
 * 宿舍用电 MVVM（M9b）：
 * - 数据来源优先级：电机一卡通（LSPosed 模块桥接 token）-> aTrust/epay 备用 -> 本地缓存；
 * - 收到模块广播（token/heartbeat）自动刷新；
 * - 模块未激活/令牌缺失时展示对应引导；
 * - 本地保存 2026-09-01 起的用电历史，供趋势图、日历和余额曲线使用。
 */
class ElectricityViewModel : ViewModel() {

    private val accountGeneration = ServiceLocator.sessionStore.generation
    private val editor = ServiceLocator.modules.admission(Builtin.ElectricityView)

    private fun current(): Boolean = try {
        accountGeneration == ServiceLocator.sessionStore.generation && editor?.commit { true } == true
    } catch (_: CancellationException) {
        false
    }
    private val repository = ServiceLocator.electricityRepository
    private val tokenStore = ServiceLocator.elecTokenStore

    private val _uiState = MutableStateFlow(ElectricityUiState())
    val uiState: StateFlow<ElectricityUiState> = _uiState.asStateFlow()
    private var loadJob: Job? = null
    private var loadGeneration = 0L

    init {
        val savedRoom = repository.roomNo
        _uiState.update { it.copy(roomNo = savedRoom) }
        syncModuleState()
        observeModuleBroadcasts()
        viewModelScope.launch {
            CampusDataChanges.events.collect {
                if (_uiState.subscriptionCount.value > 0 && current() && syncRoom(repository.roomNo)) load()
            }
        }
        observeHistoryBackfill()
        load()
    }

    /** 从存储同步模块/令牌状态（页面 onResume 时也调用） */
    fun syncModuleState() {
        if (!current()) return
        if (syncRoom(repository.roomNo)) load()
        _uiState.update {
            it.copy(
                moduleActive = tokenStore.isModuleActive(),
                tokenStatus = tokenStore.tokenStatus(),
                tokenExpiresInMillis = tokenExpiresIn(),
            )
        }
    }

    private fun tokenExpiresIn(): Long {
        if (tokenStore.tokenStatus() != ElecTokenStore.TokenStatus.VALID) return 0L
        return tokenStore.expiresAt - System.currentTimeMillis()
    }

    private fun observeModuleBroadcasts() {
        viewModelScope.launch {
            ElecCredentialBus.events.conflate().collect {
                syncModuleState()
                // A login can finish while the original request is still using the prior token.
                loadJob?.join()
                if (_uiState.value.roomNo.isNotBlank()) load(force = false)
            }
        }
    }

    /** 后台补进更早的历史后只重读本地库，并更新三张图 */
    private fun observeHistoryBackfill() {
        viewModelScope.launch {
            repository.historyState.collect { history ->
                _uiState.update { it.copy(backfilling = history.backfilling) }
            }
        }
        viewModelScope.launch {
            repository.historyUpdates.drop(1).collect { revision ->
                if (revision <= _uiState.value.data.revision) return@collect
                val generation = loadGeneration
                loadJob?.join()
                if (generation != loadGeneration || !current()) return@collect
                if (revision <= _uiState.value.data.revision) return@collect
                val fresh = try {
                    repository.load(localOnly = true)
                } catch (_: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    return@collect
                } catch (_: Exception) {
                    return@collect
                }
                if (!fresh.available || generation != loadGeneration || !current()) return@collect
                _uiState.update { state ->
                    if (fresh.roomId != state.roomNo) return@update state
                    state.copy(
                        data = state.data.copy(
                            available = true,
                            revision = fresh.revision,
                            message = if (state.data.available && state.data.updatedAt == fresh.updatedAt &&
                                state.data.remainingKwh == fresh.remainingKwh) state.data.message else fresh.message,
                            roomId = fresh.roomId,
                            updatedAt = fresh.updatedAt,
                            remainingKwh = fresh.remainingKwh,
                            yesterdayUsage = fresh.yesterdayUsage,
                            yesterdayCost = fresh.yesterdayCost,
                            estimatedDays = fresh.estimatedDays,
                            usageByDate = fresh.usageByDate,
                            earliestDate = fresh.earliestDate,
                            balanceSeries = fresh.balanceSeries,
                        ),
                    ).withCharts()
                }
            }
        }
    }

    /** Validate the very same text the user confirmed, never an old ViewModel draft. */
    fun saveRoomNo(input: String): Boolean {
        if (ServiceLocator.sessionStore.generation != accountGeneration) return false
        val value = validatedRoomNumber(input) ?: return false
        // A second window may have saved another room since this form was opened.
        val saved = try {
            repository.saveRoomNo(value, accountGeneration, editor ?: return false)
        } catch (_: CancellationException) {
            return false
        }
        if (!saved) return false
        syncRoom(value)
        load(force = true)
        return true
    }

    private fun syncRoom(value: String): Boolean {
        if (value == _uiState.value.roomNo) return false
        loadJob?.cancel()
        loadGeneration++
        _uiState.update {
            it.copy(
                roomNo = value,
                data = ElectricityRepository.ElectricityData(),
                loading = false,
                refreshing = false,
                error = null,
                barOffset = 0,
                heatmapOffset = 0,
            ).withCharts()
        }
        return true
    }

    fun load(force: Boolean = false) {
        if (!current()) return
        syncRoom(repository.roomNo)
        if (_uiState.value.loading) return
        val generation = ++loadGeneration
        _uiState.update { it.copy(loading = true, refreshing = force, error = null) }
        loadJob = viewModelScope.launch {
            fun stillCurrent(): Boolean {
                if (generation != loadGeneration || !current()) return false
                if (!syncRoom(repository.roomNo)) return true
                load()
                return false
            }
            // 先展示当前房间的本地数据，再更新在线读数。
            if (!_uiState.value.data.available) {
                runCatching { repository.load(forceRefresh = false, localOnly = true) }
                    .getOrNull()
                    ?.takeIf { it.available }
                    ?.let { cached ->
                        if (!stillCurrent() || cached.roomId != _uiState.value.roomNo) return@let
                        _uiState.update {
                            it.copy(
                                data = cached,
                                moduleActive = cached.moduleActive,
                                tokenStatus = cached.tokenStatus,
                                tokenExpiresInMillis = cached.tokenExpiresInMillis,
                                source = cached.source,
                                elecError = cached.elecError,
                            ).withCharts()
                        }
                    }
            }
            runCatching { repository.load(force) }
                .onSuccess { data ->
                    if (!stillCurrent()) return@onSuccess
                    if (data.available && data.roomId != _uiState.value.roomNo) {
                        _uiState.update { it.copy(loading = false, refreshing = false, error = "房间已更改，请刷新") }
                        return@onSuccess
                    }
                    _uiState.update {
                        it.copy(
                            loading = false,
                            refreshing = false,
                            data = data,
                            moduleActive = data.moduleActive,
                            tokenStatus = data.tokenStatus,
                            tokenExpiresInMillis = data.tokenExpiresInMillis,
                            source = data.source,
                            elecError = data.elecError,
                        ).withCharts()
                    }
                }
                .onFailure { error ->
                    if (!stillCurrent()) return@onFailure
                    if (error is kotlinx.coroutines.CancellationException) {
                        _uiState.update { it.copy(loading = false, refreshing = false) }
                        return@onFailure
                    }
                    _uiState.update {
                        it.copy(
                            loading = false,
                            refreshing = false,
                            error = com.sh1roko.sdjupocket.data.repository.ErrorMessages.friendly(error)
                                ?: "加载失败",
                        )
                    }
                }
        }
    }

    fun setBarRange(range: BarRange) {
        _uiState.update { it.copy(barRange = range, barOffset = 0).withCharts(previous = it) }
    }

    /** 趋势图往前翻一段（更早） */
    fun showEarlierBars() {
        val current = _uiState.value
        if (!current.trend.canGoEarlier) return
        _uiState.update { it.copy(barOffset = it.barOffset + 1).withCharts(previous = it) }
    }

    /** 趋势图往后翻一段（更近），到最近一段为止 */
    fun showLaterBars() {
        if (_uiState.value.barOffset == 0) return
        _uiState.update { it.copy(barOffset = it.barOffset - 1).withCharts(previous = it) }
    }

    fun showEarlierMonth() {
        val current = _uiState.value
        if (!current.heatmap.canGoEarlier) return
        _uiState.update { it.copy(heatmapOffset = it.heatmapOffset + 1).withCharts(previous = it) }
    }

    fun showLaterMonth() {
        if (_uiState.value.heatmapOffset == 0) return
        _uiState.update { it.copy(heatmapOffset = it.heatmapOffset - 1).withCharts(previous = it) }
    }

    fun setBalanceRange(range: BalanceRange) {
        _uiState.update { it.copy(balanceRange = range).withCharts(previous = it) }
    }
}
