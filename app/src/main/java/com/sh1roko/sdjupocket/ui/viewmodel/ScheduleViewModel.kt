package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleRules
import com.sh1roko.sdjupocket.data.model.ScheduleRule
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
    val schedule: ScheduleIndex = ScheduleIndex.Empty,
    val rules: ScheduleRules = ScheduleRules.Empty,
    val rulesReady: Boolean = false,
    val requestedWeek: Int? = null,
    val currentWeek: Int = Semester.weekOf(LocalDate.now()).coerceIn(1, Semester.TOTAL_WEEKS),
    /** 当前展示内容的缓存时间（毫秒） */
    val updatedAt: Long = 0L,
    /** 是否展示的是本地缓存（离线数据） */
    val fromCache: Boolean = false,
) {
    val totalWeeks get() = maxOf(schedule.totalWeeks, rules.lastWeek)
}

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

    private val ruleSession = scheduleRepository.RuleSession()
    var visibleWeek = _uiState.value.currentWeek

    suspend fun saveRule(rule: ScheduleRule, remove: Boolean = false) = ruleSession.save(rule, remove)

    init {
        viewModelScope.launch {
            ruleSession.rules.collect { rules ->
                _uiState.update { it.copy(rules = rules, rulesReady = true) }
            }
        }
        load()
    }

    // Keep a calendar selection only until the returning pager has applied it.
    fun requestWeek(week: Int?) {
        _uiState.update { it.copy(requestedWeek = week) }
    }

    fun load(forceRefresh: Boolean = false) {
        if (_uiState.value.refreshing) return
        viewModelScope.launch {
            _uiState.update { it.copy(refreshing = true, error = null) }

            // 第一步：缓存秒开（内存/SQLite，不发网络）
            if (!forceRefresh && !_uiState.value.loaded) {
                val cached = runCatching { scheduleRepository.loadCached() }.getOrNull()
                com.sh1roko.sdjupocket.data.session.DebugTrace.log(
                    "schedule cached=" + (cached != null) + " entries=" + (cached?.schedule?.size ?: 0) +
                        " updatedAt=" + (cached?.updatedAt ?: 0L),
                )
                if (cached != null) {
                    apply(cached, refreshing = true)
                } else {
                    _uiState.update { it.copy(loading = true) }
                }
            }

            // 第二步：网络刷新（失败时保留缓存）
            com.sh1roko.sdjupocket.data.session.DebugTrace.log("schedule refresh start")
            runCatching { scheduleRepository.refresh() }
                .onSuccess { result ->
                    com.sh1roko.sdjupocket.data.session.DebugTrace.log(
                        "schedule refresh ok fromCache=" + result.fromCache + " entries=" + result.schedule.size,
                    )
                    apply(result, refreshing = false)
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

    private fun apply(result: ScheduleLoadResult, refreshing: Boolean) {
        _uiState.update {
            it.copy(
                loading = false,
                refreshing = refreshing,
                loaded = true,
                error = null,
                schedule = result.schedule,
                updatedAt = result.updatedAt,
                fromCache = result.fromCache,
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
