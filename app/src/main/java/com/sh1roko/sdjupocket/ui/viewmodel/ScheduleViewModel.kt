package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.di.ServiceLocator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ScheduleUiState(
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
    /** weekIndex -> 该周课程 */
    val weeks: Map<Int, List<ScheduleEntry>> = emptyMap(),
    val totalWeeks: Int = Semester.TOTAL_WEEKS,
    val currentWeek: Int = Semester.weekOf(LocalDate.now()).coerceIn(1, Semester.TOTAL_WEEKS),
    /** 当前展示内容的缓存时间（毫秒） */
    val updatedAt: Long = 0L,
    /** 是否展示的是本地缓存（离线数据） */
    val fromCache: Boolean = false,
)

/**
 * 课表 MVVM（M7 离线可用）：
 * - 打开页面先用 SQLite 缓存秒开（无论多旧）；
 * - 随后后台刷新，成功静默替换；失败保留缓存并显示「离线数据 · 更新于 xx」；
 * - 会话过期由 SessionManager 静默续期，用户无感。
 */
class ScheduleViewModel : ViewModel() {

    private val scheduleRepository = ServiceLocator.scheduleRepository

    private val _uiState = MutableStateFlow(ScheduleUiState())
    val uiState: StateFlow<ScheduleUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load(forceRefresh: Boolean = false) {
        if (_uiState.value.refreshing) return
        viewModelScope.launch {
            _uiState.update { it.copy(refreshing = true, error = null) }

            // 第一步：缓存秒开（内存/SQLite，不发网络）
            if (!forceRefresh && !_uiState.value.loaded) {
                val cached = runCatching { scheduleRepository.loadCached() }.getOrNull()
                com.sh1roko.sdjupocket.data.session.DebugTrace.log(
                    "schedule cached=" + (cached != null) + " entries=" + (cached?.entries?.size ?: 0) +
                        " updatedAt=" + (cached?.updatedAt ?: 0L),
                )
                if (cached != null) {
                    apply(cached, fromCache = true)
                } else {
                    _uiState.update { it.copy(loading = true) }
                }
            }

            // 第二步：网络刷新（失败时保留缓存）
            com.sh1roko.sdjupocket.data.session.DebugTrace.log("schedule refresh start")
            runCatching { scheduleRepository.refresh() }
                .onSuccess { result ->
                    com.sh1roko.sdjupocket.data.session.DebugTrace.log(
                        "schedule refresh ok fromCache=" + result.fromCache + " entries=" + result.entries.size,
                    )
                    apply(result, fromCache = result.fromCache)
                }
                .onFailure { error ->
                    com.sh1roko.sdjupocket.data.session.DebugTrace.log(
                        "schedule refresh failed: " + error.javaClass.simpleName + " " + error.message,
                    )
                    _uiState.update { state ->
                        if (state.loaded) {
                            state.copy(
                                loading = false,
                                refreshing = false,
                                fromCache = true,
                                error = null,
                            )
                        } else {
                            state.copy(
                                loading = false,
                                refreshing = false,
                                error = com.sh1roko.sdjupocket.data.repository.ErrorMessages.friendly(error)
                                    ?: "课表加载失败，请检查网络",
                            )
                        }
                    }
                }
        }
    }

    fun onWeekSelected(week: Int) {
        if (week != _uiState.value.currentWeek) {
            _uiState.update { it.copy(currentWeek = week) }
        }
    }

    private fun apply(result: ScheduleLoadResult, fromCache: Boolean) {
        val weeks = result.entries.groupBy { it.weekIndex }
        val maxWeek = weeks.keys.maxOrNull() ?: Semester.TOTAL_WEEKS
        _uiState.update {
            it.copy(
                loading = false,
                refreshing = false,
                loaded = true,
                error = null,
                weeks = weeks,
                totalWeeks = maxOf(Semester.TOTAL_WEEKS, maxWeek),
                updatedAt = result.updatedAt,
                fromCache = fromCache,
            )
        }
    }

    companion object {
        /** UI 用：把缓存时间格式化成「MM-dd HH:mm」 */
        fun formatUpdatedAt(millis: Long): String {
            if (millis <= 0L) return ""
            val time = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDateTime()
            return time.format(DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT))
        }
    }
}
