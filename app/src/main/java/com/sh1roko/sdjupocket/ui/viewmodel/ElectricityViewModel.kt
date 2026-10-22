package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.repository.ElectricityRepository
import com.sh1roko.sdjupocket.di.ServiceLocator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
)

/**
 * 宿舍用电 MVVM：数据源不可用时展示空态；debug 下可注入示例数据验证图表。
 */
class ElectricityViewModel : ViewModel() {

    private val repository = ServiceLocator.electricityRepository

    private val _uiState = MutableStateFlow(ElectricityUiState())
    val uiState: StateFlow<ElectricityUiState> = _uiState.asStateFlow()

    init {
        val savedRoom = repository.roomNo
        _uiState.update { it.copy(roomNo = savedRoom, roomNoDraft = savedRoom) }
        load()
    }

    fun onRoomNoChange(value: String) {
        _uiState.update { it.copy(roomNoDraft = value) }
    }

    /** 保存房间号并立即查询 */
    fun saveRoomNo() {
        val value = _uiState.value.roomNoDraft.trim()
        repository.saveRoomNo(value)
        _uiState.update { it.copy(roomNo = value) }
        load(force = true)
    }

    fun load(force: Boolean = false) {
        if (_uiState.value.loading) return
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, refreshing = force, error = null) }
            runCatching { repository.load(force) }
                .onSuccess { data ->
                    _uiState.update { it.copy(loading = false, refreshing = false, data = data) }
                }
                .onFailure { error ->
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
