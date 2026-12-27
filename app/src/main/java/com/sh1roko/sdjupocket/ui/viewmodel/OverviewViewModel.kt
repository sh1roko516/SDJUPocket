package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.model.ElectricityHistory
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleRules
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.data.repository.ErrorMessages
import com.sh1roko.sdjupocket.data.repository.estimateElectricityDays
import com.sh1roko.sdjupocket.data.session.launchFor
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.Builtin
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class OverviewUiState(
    val userName: String = "",
    val loginName: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    // ---- 今日课表 ----
    val todayTitle: String = "",
    val todayDetail: String = "",
    val semester: Semester? = null,
    val tomorrowCourses: List<ScheduleEntry> = emptyList(),
    val todayCourses: List<ScheduleEntry> = emptyList(),
    val scheduleError: String? = null,
    /** 今日课表是否来自本地缓存（离线数据） */
    val scheduleFromCache: Boolean = false,
    val scheduleUpdatedAt: Long = 0L,
    // ---- 宿舍电量 ----
    val roomNo: String = "",
    val electricityAvailable: Boolean = false,
    val remainingKwh: Double = 0.0,
    val yesterdayUsage: Double? = null,
    val powerDate: String = "",
    val estimatedDays: Double? = null,
    val electricityError: String? = null,
    // ---- 校园卡 ----
    val cardAvailable: Boolean = false,
    val cardBalance: Double? = null,
    val balanceDate: String = "",
    val weekSpend: Double = 0.0,
    val monthSpend: Double = 0.0,
    val todaySpend: Double = 0.0,
    val cardError: String? = null,
)

/**
 * 概览 MVVM（M6）：
 * - 今日课表：上课中进度 / 下一节倒计时（30s tick）
 * - 宿舍电量：有房间号显示剩余电量 + 可用天数；无房间号显示引导
 * - 校园卡：余额 + 今日消费
 * 刷新时课表 / 电费 / 校园卡 **并行** 拉取，任一失败只影响自己那张卡的错误提示。
 */
class OverviewViewModel : ViewModel() {

    private val authRepository = ServiceLocator.authRepository
    private val modules = ServiceLocator.modules
    private val snapshot = modules.current
    private fun current() = modules.current.let { next ->
        snapshot.activation(Builtin.ScheduleData) === next.activation(Builtin.ScheduleData) &&
            snapshot.activation(Builtin.Electricity) === next.activation(Builtin.Electricity) &&
            snapshot.activation(Builtin.Card) === next.activation(Builtin.Card)
    }
    private val scheduleRepository get() = ServiceLocator.scheduleRepository
    private val cardRepository get() = ServiceLocator.cardRepository
    private val electricityRepository get() = ServiceLocator.electricityRepository

    private var schedule = ScheduleIndex.Empty
    private var allRules = emptyList<ScheduleRule>()
    private var rules = ScheduleRules.Empty
    private var cachedDay: String? = null
    private var dayEntries: List<ScheduleEntry> = emptyList()
    private var electricityGeneration = 0L

    private val _uiState = MutableStateFlow(
        OverviewUiState(
            userName = authRepository.userName,
            loginName = authRepository.loginName,
            roomNo = if (snapshot.enabled(Builtin.Electricity)) electricityRepository.roomNo else "",
        ),
    )
    val uiState: StateFlow<OverviewUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launchFor(modules, Builtin.ScheduleData) {
            try {
                scheduleRepository.RuleSession().rules.collect {
                    allRules = it
                    rules = ScheduleRules(it, schedule.semester)
                    cachedDay = null
                    updateToday()
                }
            } finally {
                if (!modules.current.enabled(Builtin.ScheduleData)) {
                    _uiState.update { it.copy(semester = null, todayCourses = emptyList(), tomorrowCourses = emptyList()) }
                }
            }
        }
        observeElecCredentials()
        observeElectricityHistory()
    }

    /** LSPosed 模块推送电费 token 后，概览的「宿舍电量」卡自动刷新 */
    private fun observeElecCredentials() {
        viewModelScope.launchFor(modules, Builtin.Electricity) {
            com.sh1roko.sdjupocket.data.remote.elec.ElecCredentialBus.events.collect {
                if (OverviewItem.Electricity in visible) loadElectricity(force = false)
            }
        }
    }

    private fun observeElectricityHistory() {
        viewModelScope.launchFor(modules, Builtin.Electricity) {
            electricityRepository.historyUpdates.drop(1).collect {
                if (OverviewItem.Electricity !in visible) return@collect
                val generation = electricityGeneration
                val fresh = runCatching { electricityRepository.load(localOnly = true) }
                    .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                    .getOrNull()
                if (fresh == null || !fresh.available || generation != electricityGeneration) return@collect
                _uiState.update { state ->
                    if (!state.electricityAvailable || state.roomNo != fresh.roomId) return@update state
                    state.copy(
                        yesterdayUsage = fresh.yesterdayUsage,
                        estimatedDays = estimateElectricityDays(
                            state.remainingKwh,
                            fresh.usageByDate,
                            ElectricityHistory.today(),
                        ),
                    )
                }
            }
        }
    }

    private var visible = emptyList<OverviewItem>()
    private var batches = 0

    /** Load newly visible cards and reconcile room changes made on the detail screen. */
    fun onScreenShown(items: List<OverviewItem>) {
        if (!current()) return
        val previous = visible
        visible = items.filter(modules.current::allows)
        val added = visible - previous.toSet()
        if (OverviewItem.Electricity in visible) {
            val room = electricityRepository.roomNo
            if (room != _uiState.value.roomNo) {
                electricityGeneration++
                _uiState.update {
                    it.copy(
                        roomNo = room,
                        electricityAvailable = false,
                        remainingKwh = 0.0,
                        estimatedDays = null,
                        electricityError = null,
                    )
                }
                if (OverviewItem.Electricity !in added) {
                    viewModelScope.launchFor(modules, Builtin.Electricity) { loadElectricity(force = false) }
                }
            }
        }
        if (added.isNotEmpty()) loadAll(added, force = false)
    }

    /** 右上角刷新：课表 + 电费 + 校园卡 + 用户信息 并行刷新 */
    fun refresh(items: List<OverviewItem>) {
        if (current()) loadAll(items.filter(modules.current::allows), force = true, refreshUser = true)
    }

    private fun loadAll(items: List<OverviewItem>, force: Boolean, refreshUser: Boolean = false) {
        batches++
        _uiState.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                coroutineScope {
                    if (OverviewItem.Schedule in items) launchFor(modules, Builtin.ScheduleData) { loadSchedule(force) }
                    else if (OverviewItem.Clock in items) launchFor(modules, Builtin.ScheduleData) {
                        // The clock can reuse an offline calendar without triggering a course refresh.
                        val calendar = runCatching { scheduleRepository.loadCached()?.schedule?.semester }
                            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                            .getOrNull()
                        if (calendar != null && current()) _uiState.update { it.copy(semester = calendar) }
                    }
                    if (OverviewItem.Electricity in items) launchFor(modules, Builtin.Electricity) { loadElectricity(force) }
                    if (OverviewItem.Card in items) launchFor(modules, Builtin.Card) { loadCard(force) }
                    if (refreshUser) launch { refreshUser() }
                }
            } finally {
                if (--batches == 0) _uiState.update { it.copy(loading = false) }
            }
        }
    }

    private suspend fun loadSchedule(force: Boolean) {
        // 先渲染本地缓存（SQLite，秒开/离线可用），再后台刷新
        if (!force) {
            runCatching { scheduleRepository.loadCached() }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                .getOrNull()
                ?.let { applySchedule(it) }
        }
        runCatching { scheduleRepository.refresh() }
            .onSuccess { result -> applySchedule(result) }
            .onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (schedule.size > 0) {
                    // 有缓存时保持展示，只在卡片里给小字提示
                    _uiState.update { it.copy(scheduleError = null, scheduleFromCache = true) }
                } else {
                    _uiState.update {
                        it.copy(
                            scheduleError = ErrorMessages.friendly(error) ?: "课表加载失败",
                            todayTitle = "今日课表",
                            todayDetail = "课表加载失败，点右上角刷新重试",
                        )
                    }
                }
            }
    }

    private fun applySchedule(result: com.sh1roko.sdjupocket.data.model.ScheduleLoadResult) {
        if (!current()) return
        schedule = result.schedule
        rules = ScheduleRules(allRules, schedule.semester)
        cachedDay = null
        _uiState.update {
            it.copy(
                semester = schedule.semester,
                scheduleError = if (result.fromCache) null else result.error,
                scheduleFromCache = result.fromCache,
                scheduleUpdatedAt = result.updatedAt,
            )
        }
        updateToday()
    }

    private suspend fun loadElectricity(force: Boolean) {
        val room = electricityRepository.roomNo
        val generation = ++electricityGeneration
        fun isCurrent() = generation == electricityGeneration && room == electricityRepository.roomNo
        // 秒开：先渲染本地缓存，避免概览卡先显示「暂无用电数据」
        if (!_uiState.value.electricityAvailable) {
            runCatching { electricityRepository.load(forceRefresh = false, localOnly = true) }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                .onSuccess { data ->
                    if (data.available && isCurrent()) {
                        _uiState.update {
                            it.copy(
                                roomNo = room,
                                electricityAvailable = true,
                                remainingKwh = data.remainingKwh,
                                yesterdayUsage = data.yesterdayUsage,
                                powerDate = data.updatedAt,
                                estimatedDays = data.estimatedDays,
                                electricityError = null,
                            )
                        }
                    }
                }
        }
        runCatching { electricityRepository.load(force) }
            .onSuccess { data ->
                if (!isCurrent()) return@onSuccess
                _uiState.update {
                    it.copy(
                        roomNo = room,
                        electricityAvailable = data.available,
                        remainingKwh = data.remainingKwh,
                        yesterdayUsage = data.yesterdayUsage,
                        powerDate = data.updatedAt,
                        estimatedDays = data.estimatedDays,
                        electricityError = if (data.available) null else data.message,
                    )
                }
            }
            .onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (!isCurrent()) return@onFailure
                _uiState.update {
                    it.copy(
                        roomNo = room,
                        electricityAvailable = false,
                        electricityError = ErrorMessages.friendly(error) ?: "用电数据加载失败",
                    )
                }
            }
    }

    private suspend fun loadCard(force: Boolean) {
        runCatching { cardRepository.load(force, overview = true) }
            .onSuccess { data ->
                _uiState.update {
                    it.copy(
                        cardAvailable = data.available,
                        cardBalance = data.balance,
                        todaySpend = data.todaySpend,
                        weekSpend = data.weekSpend,
                        monthSpend = data.monthSpend,
                        balanceDate = data.updatedAt,
                        cardError = data.message,
                    )
                }
            }
            .onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                _uiState.update {
                    it.copy(
                        cardAvailable = false,
                        cardError = ErrorMessages.friendly(error) ?: "校园卡加载失败",
                    )
                }
            }
    }

    private suspend fun refreshUser() {
        runCatching { authRepository.refreshUser() }
            .onSuccess { user ->
                _uiState.update { it.copy(userName = user.userName, loginName = user.loginName) }
            }
            .onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                _uiState.update {
                    it.copy(error = ErrorMessages.friendly(error) ?: "用户信息刷新失败")
                }
            }
    }

    fun onClockTick() {
        if (OverviewItem.Schedule in visible && schedule.size > 0) updateToday()
    }

    private fun updateToday() {
        val now = LocalDateTime.now()
        val todayKey = now.toLocalDate().toString()
        if (cachedDay != todayKey) {
            dayEntries = rules.entriesOn(schedule, now.toLocalDate())
            val tomorrow = rules.entriesOn(schedule, now.toLocalDate().plusDays(1))
            _uiState.update { it.copy(tomorrowCourses = tomorrow) }
            cachedDay = todayKey
        }
        val todays = dayEntries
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
