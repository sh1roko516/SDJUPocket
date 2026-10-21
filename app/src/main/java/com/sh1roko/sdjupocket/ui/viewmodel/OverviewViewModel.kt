package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.di.ServiceLocator
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

data class OverviewUiState(
    val userName: String = "",
    val loginName: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    /** 今日课表卡片主标题（上课中 / 下一节 / 没课…） */
    val todayTitle: String = "课表加载中…",
    /** 进度或倒计时等副标题 */
    val todayDetail: String = "",
    val todayCourses: List<ScheduleEntry> = emptyList(),
    val scheduleError: String? = null,
)

/**
 * 概览 MVVM：
 * - 姓名学号（mportal）
 * - 今日课表卡片：上课中显示进度，否则显示下一节倒计时（30s 刷新一次时间）
 */
class OverviewViewModel : ViewModel() {

    private val authRepository = ServiceLocator.authRepository
    private val scheduleRepository = ServiceLocator.scheduleRepository

    private var schedule: List<ScheduleEntry> = emptyList()

    private val _uiState = MutableStateFlow(
        OverviewUiState(
            userName = authRepository.userName,
            loginName = authRepository.loginName,
        ),
    )
    val uiState: StateFlow<OverviewUiState> = _uiState.asStateFlow()

    init {
        loadSchedule()
        startTicker()
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            runCatching { authRepository.refreshUser() }
                .onSuccess { user ->
                    _uiState.update {
                        it.copy(loading = false, userName = user.userName, loginName = user.loginName)
                    }
                }
                .onFailure { error ->
                    _uiState.update { it.copy(loading = false, error = error.message ?: "刷新失败") }
                }
        }
        loadSchedule(force = true)
    }

    private fun loadSchedule(force: Boolean = false) {
        viewModelScope.launch {
            runCatching { scheduleRepository.loadSchedule(force) }
                .onSuccess { entries ->
                    schedule = entries
                    _uiState.update { it.copy(scheduleError = null) }
                    updateToday()
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            scheduleError = error.message ?: "课表加载失败",
                            todayTitle = "今日课表",
                            todayDetail = "课表加载失败，可下拉重试",
                        )
                    }
                }
        }
    }

    private fun startTicker() {
        viewModelScope.launch {
            while (isActive) {
                if (schedule.isNotEmpty()) updateToday()
                delay(30_000L)
            }
        }
    }

    private fun updateToday() {
        val todayKey = LocalDate.now().toString()
        val todays = schedule.filter { it.date == todayKey }.sortedBy { it.slot }
        val now = LocalDateTime.now()
        if (todays.isEmpty()) {
            _uiState.update {
                it.copy(todayCourses = todays, todayTitle = "今天没课", todayDetail = "好好休息")
            }
            return
        }
        for (entry in todays) {
            val start = toDateTime(entry.date, entry.startTime)
            val end = toDateTime(entry.date, entry.endTime)
            if (!now.isBefore(start) && now.isBefore(end)) {
                val total = Duration.between(start, end).toMinutes().coerceAtLeast(1L)
                val done = Duration.between(start, now).toMinutes().coerceAtLeast(0L)
                val percent = (done * 100L / total).toInt().coerceIn(0, 100)
                _uiState.update {
                    it.copy(
                        todayCourses = todays,
                        todayTitle = "上课中 · " + entry.name,
                        todayDetail = entry.startTime + "-" + entry.endTime + " · " + percent + "%" + placeSuffix(entry),
                    )
                }
                return
            }
        }
        val next = todays.firstOrNull { toDateTime(it.date, it.startTime).isAfter(now) }
        if (next == null) {
            _uiState.update {
                it.copy(
                    todayCourses = todays,
                    todayTitle = "今天的课已结束",
                    todayDetail = "共 " + todays.size + " 节课",
                )
            }
            return
        }
        val minutes = Duration.between(now, toDateTime(next.date, next.startTime)).toMinutes().coerceAtLeast(0L)
        val countdown = if (minutes >= 60L) {
            (minutes / 60L).toString() + " 小时 " + (minutes % 60L) + " 分钟后"
        } else {
            minutes.toString() + " 分钟后"
        }
        _uiState.update {
            it.copy(
                todayCourses = todays,
                todayTitle = "下一节 " + next.startTime + " · " + next.name,
                todayDetail = countdown + placeSuffix(next),
            )
        }
    }

    private fun placeSuffix(entry: ScheduleEntry): String {
        if (entry.place.isBlank()) return ""
        val short = entry.place.split(" ").lastOrNull()?.takeIf { it.isNotBlank() } ?: entry.place
        return " · " + short
    }

    private fun toDateTime(date: String, time: String): LocalDateTime =
        LocalDate.parse(date).atTime(LocalTime.parse(normalizeTime(time)))

    private fun normalizeTime(time: String): String {
        val trimmed = time.trim()
        return if (trimmed.length == 5) trimmed else trimmed.take(5)
    }
}
