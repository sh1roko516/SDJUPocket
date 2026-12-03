package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.local.ElecTokenStore
import com.sh1roko.sdjupocket.data.remote.elec.ElecCredentialBus
import com.sh1roko.sdjupocket.data.repository.ElectricityRepository
import com.sh1roko.sdjupocket.di.ServiceLocator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job

/** 柱状图时间档位 */
enum class BarRange(val label: String) {
    Day("日"),
    Week("周"),
    Month("月"),
}

/** 余额折线时间档位 */
enum class BalanceRange(val label: String, val days: Int) {
    D7("7天", 7),
    D30("30天", 30),
    D90("90天", 90),
}

data class ElectricityUiState(
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val data: ElectricityRepository.ElectricityData = ElectricityRepository.ElectricityData(),
    val barRange: BarRange = BarRange.Day,
    val balanceRange: BalanceRange = BalanceRange.D30,
    val error: String? = null,
    /** 已保存的房间号 */
    val roomNo: String = "",
    /** 输入框里的草稿（未保存） */
    val roomNoDraft: String = "",
    /** LSPosed 模块心跳（5 分钟内） */
    val moduleActive: Boolean = false,
    val tokenStatus: ElecTokenStore.TokenStatus = ElecTokenStore.TokenStatus.MISSING,
    val tokenExpiresInMillis: Long = 0L,
    val source: ElectricityRepository.Source = ElectricityRepository.Source.NONE,
    val elecError: String? = null,
)

/**
 * 宿舍用电 MVVM（M9b）：
 * - 数据来源优先级：电机一卡通（LSPosed 模块桥接 token） -> aTrust/epay 备用 -> 本地缓存；
 * - 收到模块广播（token/heartbeat）自动刷新；
 * - 模块未激活/令牌缺失时展示对应引导。
 */
class ElectricityViewModel : ViewModel() {

    private val repository = ServiceLocator.electricityRepository
    private val tokenStore = ServiceLocator.elecTokenStore

    private val _uiState = MutableStateFlow(ElectricityUiState())
    val uiState: StateFlow<ElectricityUiState> = _uiState.asStateFlow()
    private var loadJob: Job? = null
    private var loadGeneration = 0L

    init {
        val savedRoom = repository.roomNo
        _uiState.update { it.copy(roomNo = savedRoom, roomNoDraft = savedRoom) }
        syncModuleState()
        observeModuleBroadcasts()
        load()
    }

    /** 从存储同步模块/令牌状态（页面 onResume 时也调用） */
    fun syncModuleState() {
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
            ElecCredentialBus.events.collect {
                syncModuleState()
                load(force = false)
            }
        }
    }

    fun onRoomNoChange(value: String) {
        _uiState.update { it.copy(roomNoDraft = value) }
    }

    /** 保存房间号并立即查询 */
    fun saveRoomNo(): Boolean {
        val value = _uiState.value.roomNoDraft.trim()
        if (!value.matches(Regex("[0-9]{6}"))) {
            _uiState.update { it.copy(error = "请输入 6 位数字房间号") }
            return false
        }
        loadJob?.cancel()
        loadGeneration++
        repository.saveRoomNo(value)
        _uiState.update { it.copy(roomNo = value, data = ElectricityRepository.ElectricityData(), loading = false, refreshing = false, error = null) }
        load(force = true)
        return true
    }

    fun load(force: Boolean = false) {
        if (_uiState.value.loading) return
        val generation = ++loadGeneration
        _uiState.update { it.copy(loading = true, refreshing = force, error = null) }
        loadJob = viewModelScope.launch {
            // 秒开：先渲染本地 SQLite 缓存（有缓存时不会先闪「数据接入中」）
            if (!_uiState.value.data.available) {
                runCatching { repository.load(forceRefresh = false, localOnly = true) }
                    .getOrNull()
                    ?.takeIf { it.available }
                    ?.let { cached ->
                        if (generation != loadGeneration) return@let
                        _uiState.update {
                            it.copy(
                                data = cached,
                                moduleActive = cached.moduleActive,
                                tokenStatus = cached.tokenStatus,
                                tokenExpiresInMillis = cached.tokenExpiresInMillis,
                                source = cached.source,
                                elecError = cached.elecError,
                            )
                        }
                    }
            }
            runCatching { repository.load(force) }
                .onSuccess { data ->
                    if (generation != loadGeneration) return@onSuccess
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
                        )
                    }
                }
                .onFailure { error ->
                    if (generation != loadGeneration || error is kotlinx.coroutines.CancellationException) return@onFailure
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
        _uiState.update { it.copy(barRange = range) }
    }

    fun setBalanceRange(range: BalanceRange) {
        _uiState.update { it.copy(balanceRange = range) }
    }

    /** 调试：清空本地数据后重新加载（回到空态） */
    fun clearLocalData() {
        viewModelScope.launch {
            runCatching { repository.clearLocalData() }
            load(force = true)
        }
    }

    /** 调试：注入示例数据后重新加载 */
    fun seedSampleData() {
        viewModelScope.launch {
            runCatching { repository.seedSampleData() }
            load(force = true)
        }
    }
}
