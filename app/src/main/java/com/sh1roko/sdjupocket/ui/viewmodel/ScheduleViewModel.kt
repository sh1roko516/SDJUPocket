package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.di.ServiceLocator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

data class ScheduleUiState(
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
    /** weekIndex -> 该周课程 */
    val weeks: Map<Int, List<ScheduleEntry>> = emptyMap(),
    val totalWeeks: Int = Semester.TOTAL_WEEKS,
    val currentWeek: Int = Semester.weekOf(LocalDate.now()).coerceIn(1, Semester.TOTAL_WEEKS),
)

/**
 * 课表 MVVM：一次拉整学期，按教学周分组；翻周只是切页，不再发请求。
 * 刷新（下拉/按钮）会强制重新拉一次（绕过缓存）。
 */
class ScheduleViewModel : ViewModel() {

    private val scheduleRepository = ServiceLocator.scheduleRepository

    private val _uiState = MutableStateFlow(ScheduleUiState())
    val uiState: StateFlow<ScheduleUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load(forceRefresh: Boolean = false) {
        if (_uiState.value.loading) return
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, refreshing = forceRefresh, error = null) }
            runCatching { scheduleRepository.loadSchedule(forceRefresh) }
                .onSuccess { entries ->
                    val weeks = entries.groupBy { it.weekIndex }
                    val maxWeek = weeks.keys.maxOrNull() ?: Semester.TOTAL_WEEKS
                    _uiState.update {
                        it.copy(
                            loading = false,
                            refreshing = false,
                            loaded = true,
                            error = null,
                            weeks = weeks,
                            totalWeeks = maxOf(Semester.TOTAL_WEEKS, maxWeek),
                        )
                    }
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            loading = false,
                            refreshing = false,
                            error = error.message ?: "课表加载失败，请检查网络",
                        )
                    }
                }
        }
    }

    fun onWeekSelected(week: Int) {
        if (week != _uiState.value.currentWeek) {
            _uiState.update { it.copy(currentWeek = week) }
        }
    }
}
