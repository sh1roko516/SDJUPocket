package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleRules
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.data.model.campusTimeZone
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.features.schedule.adjacentTerm
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ScheduleUiState(
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
    val schedule: ScheduleIndex = ScheduleIndex.Empty,
    val rules: ScheduleRules = ScheduleRules.Empty,
    val rulesReady: Boolean = false,
    val rulesError: String? = null,
    val requestedWeek: Int? = null,
    val term: AcademicTerm = AcademicTerm.current(),
    val cachedTermKeys: List<String> = emptyList(),
    /** 当前展示内容的缓存时间（毫秒） */
    val updatedAt: Long = 0L,
    /** 是否展示的是本地缓存（离线数据） */
    val fromCache: Boolean = false,
) {
    val semester: Semester get() = schedule.semester
    val totalWeeks get() = maxOf(schedule.totalWeeks, rules.lastWeek)

    internal fun weekToOpen(date: LocalDate): Int? = if (!loaded || !rulesReady) null
        else semester.weekOf(date).takeIf { it in 1..totalWeeks } ?: 1
}

/**
 * 课表 MVVM（M7 离线可用）：
 * - 打开页面先用 SQLite 缓存秒开（无论多旧）；
 * - 随后后台刷新，成功静默替换；失败保留缓存并显示「离线数据 · 更新于 xx」；
 * - 会话过期由 SessionManager 静默续期，用户无感。
 */
class ScheduleViewModel : ViewModel() {

    private val schedule = ServiceLocator.schedule

    private val _uiState = MutableStateFlow(ScheduleUiState(term = schedule.selectedTerm()))
    val uiState: StateFlow<ScheduleUiState> = _uiState.asStateFlow()
    private var allRules: List<ScheduleRule>? = null
    private var request: Job? = null
    var visibleWeek by mutableIntStateOf(1)

    suspend fun saveRule(rule: ScheduleRule, remove: Boolean = false) {
        val state = _uiState.value
        check(state.loaded && state.rulesReady && rule.term == state.semester.firstMonday.toString())
        schedule.save(rule, remove)
    }

    init {
        viewModelScope.launch {
            schedule.rules.collect { rows ->
                allRules = rows
                val state = _uiState.value
                if (rows == null) {
                    _uiState.value = state.copy(
                        rulesReady = false, rules = ScheduleRules.Empty, rulesError = "未能读取课程规则，请重试",
                    )
                    return@collect
                }
                val next = state.copy(rules = ScheduleRules(rows, state.semester), rulesReady = true, rulesError = null)
                _uiState.value = if (state.rulesReady) next else resolveWeek(next)
            }
        }
        load()
        viewModelScope.launch {
            val keys = try {
                schedule.cachedTermKeys()
            } catch (_: android.database.sqlite.SQLiteException) {
                emptyList()
            }
            _uiState.update { it.copy(cachedTermKeys = keys) }
        }
    }

    fun requestWeek(week: Int?) {
        _uiState.update { it.copy(requestedWeek = week) }
    }

    private var pendingDate: LocalDate? = null
    private var dateLookup: Job? = null

    // The rules may extend the semester. Keep the requested date until both sources arrive.
    private fun resolveWeek(state: ScheduleUiState): ScheduleUiState {
        val week = state.weekToOpen(pendingDate ?: LocalDate.now(campusTimeZone)) ?: return state
        visibleWeek = week
        pendingDate = null
        return state.copy(requestedWeek = week)
    }

    fun showToday(tomorrow: Boolean = false) {
        val date = LocalDate.now(campusTimeZone).plusDays(if (tomorrow) 1L else 0L)
        dateLookup?.cancel()
        dateLookup = viewModelScope.launch {
            val target = if (adjacentTerm(date) == null) AcademicTerm.current(date) else try {
                schedule.localWindow(date, includeTomorrow = false).termFor(date)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                AcademicTerm.current(date)
            }
            openDate(target, date)
        }
    }

    private fun openDate(target: AcademicTerm, date: LocalDate) {
        pendingDate = date
        val state = _uiState.value
        if (target != state.term) {
            changeTerm(target)
        } else if (state.loaded) {
            _uiState.value = resolveWeek(state)
        } else {
            load()
        }
    }

    fun selectTerm(term: AcademicTerm) {
        dateLookup?.cancel()
        pendingDate = null
        changeTerm(term)
    }

    private fun changeTerm(term: AcademicTerm) {
        if (term == _uiState.value.term) return
        request?.cancel()
        visibleWeek = 1
        _uiState.value = ScheduleUiState(
            term = term, rulesReady = allRules != null, rulesError = _uiState.value.rulesError,
            cachedTermKeys = _uiState.value.cachedTermKeys,
        )
        load()
    }

    fun load(forceRefresh: Boolean = false) {
        val start = _uiState.value
        if (start.rulesError != null) schedule.retryRules()
        if (start.refreshing) return
        val term = start.term
        request = viewModelScope.launch {
            _uiState.update { it.copy(refreshing = true, loading = !it.loaded, error = null) }
            if (!forceRefresh && !start.loaded) {
                val cached = try {
                    schedule.loadCached(term)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                if (cached != null) apply(term, cached, refreshing = true)
            }
            try {
                apply(term, schedule.refresh(term), refreshing = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _uiState.update { state ->
                    if (state.term != term) state
                    else state.copy(
                        loading = false, refreshing = false, fromCache = state.loaded,
                        error = if (state.loaded) null else "未能获取${term.label}课表，请检查网络或确认教务已发布",
                    )
                }
            }
        }
    }

    private fun apply(term: AcademicTerm, result: ScheduleLoadResult, refreshing: Boolean) {
        val state = _uiState.value
        if (state.term != term) return
        val semester = result.schedule.semester
        val rules = if (state.loaded && semester == state.semester) state.rules else ScheduleRules(allRules.orEmpty(), semester)
        val reset = !state.loaded || state.semester.firstMonday != semester.firstMonday
        if (reset) schedule.rememberTerm(term)
        val next = state.copy(
            loading = false, refreshing = refreshing, loaded = true, error = null,
            schedule = result.schedule, updatedAt = result.updatedAt, fromCache = result.fromCache,
            rules = rules,
        )
        _uiState.value = if (reset) resolveWeek(next) else next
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
