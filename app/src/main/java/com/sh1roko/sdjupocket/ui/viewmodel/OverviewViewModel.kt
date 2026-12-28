package com.sh1roko.sdjupocket.ui.viewmodel

import com.sh1roko.sdjupocket.di.ScheduleHost
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ElectricityHistory
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.ScheduleProjection
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleWindow
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.data.model.campusTimeZone
import com.sh1roko.sdjupocket.data.remote.elec.ElecCredentialBus
import com.sh1roko.sdjupocket.data.repository.ErrorMessages
import com.sh1roko.sdjupocket.data.repository.estimateElectricityDays
import com.sh1roko.sdjupocket.data.session.launchFor
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.features.schedule.adjacentTerm
import com.sh1roko.sdjupocket.modules.Builtin
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class OverviewUiState(
    val userName: String = "",
    val loginName: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    // ---- 今日课表 ----
    val todayTitle: String = "",
    val todayDetail: String = "",
    val semester: Semester? = null,
    val adjacentTerm: Boolean = false,
    val adjacentUpdatedAt: Long? = null,
    val todayOrigin: ScheduleOrigin? = null,
    val tomorrowOrigin: ScheduleOrigin? = null,
    val tomorrowCourses: List<ScheduleEntry> = emptyList(),
    val todayCourses: List<ScheduleEntry> = emptyList(),
    val scheduleError: String? = null,
    val scheduleRulesUnavailable: Boolean = false,
    val tomorrowRulesUnavailable: Boolean = false,
    val tomorrowRulesLoading: Boolean = false,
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
class OverviewViewModel internal constructor(private val schedules: () -> ScheduleHost) : ViewModel() {
    constructor() : this(ServiceLocator::schedule)

    private val session = ServiceLocator.sessionStore
    private val accountGeneration = session.generation
    private val modules = ServiceLocator.modules
    private val snapshot = modules.current
    private fun current() = session.generation == accountGeneration && modules.current.let { next ->
        snapshot.activation(Builtin.ScheduleData) === next.activation(Builtin.ScheduleData) &&
            snapshot.activation(Builtin.Electricity) === next.activation(Builtin.Electricity) &&
            snapshot.activation(Builtin.Card) === next.activation(Builtin.Card)
    }

    private var scheduleDay = LocalDate.now(campusTimeZone)
    private var scheduleRequest = 0L
    private var refreshingSchedule: Long? = null
    private var scheduleTerms = emptySet<AcademicTerm>()
    private var scheduleVersion = -1L
    private var snapshots = emptyMap<AcademicTerm, ScheduleLoadResult>()
    private var schoolRules: List<ScheduleRule>? = null
    private var schoolRulesFailed = false
    private var scheduleFailure: String? = null
    private var dayAvailable = false
    private var electricityGeneration = 0L

    private val _uiState = MutableStateFlow(
        OverviewUiState(
            userName = session.userName,
            loginName = session.loginName,
        ),
    )
    val uiState: StateFlow<OverviewUiState> = _uiState.asStateFlow()

    // Resolve lazy repositories on IO too. A session switch while the work is queued must
    // never let an old overview start work in the new account.
    private suspend fun <R, T> readOnIo(repository: () -> R, block: suspend R.() -> T): T =
        withContext(Dispatchers.IO) {
            session.accounts.check(accountGeneration)
            val source = repository()
            session.accounts.check(accountGeneration)
            source.block().also { session.accounts.check(accountGeneration) }
        }

    private var scheduleObserver: Job? = null
    private var electricityObserver: Job? = null
    private var credentialRevision = ElecCredentialBus.revision.value
    private var historyRevision = 0L

    private fun observeSchedule(refreshOnEntry: Boolean) =
        viewModelScope.launchFor(modules, Builtin.ScheduleData) {
            try {
                val host = readOnIo(schedules) { this }
                if (OverviewItem.Schedule in visible) launch {
                    host.rules.collect { rows ->
                        if (!current()) return@collect
                        schoolRules = rows
                        schoolRulesFailed = rows == null
                        if (scheduleVersion == host.sourceChanges.value.version &&
                            snapshots.values.any { it.origin == ScheduleOrigin.SCHOOL }) {
                            projectSchedule()
                        }
                    }
                }
                var written = host.schoolWrites.value
                launch {
                    host.schoolWrites.collect { revision ->
                        val changed = scheduleTerms.any { revision.changedSince(written, it) }
                        written = revision
                        if (changed && current() && refreshingSchedule != scheduleRequest) loadSchedule(refresh = false)
                    }
                }
                var first = true
                host.sourceChanges.collectLatest {
                    val refresh = first && refreshOnEntry && !host.keepRestoredOverview(AcademicTerm.current(scheduleDay))
                    if (!first) clearSchedule()
                    first = false
                    if (refresh) loadAll(listOf(OverviewItem.Schedule), force = false)
                    else loadSchedule(refresh = false)
                }
            } finally {
                if (!modules.current.enabled(Builtin.ScheduleData)) clearSchedule()
            }
        }

    private fun observeElectricity() =
        viewModelScope.launchFor(modules, Builtin.Electricity) {
            launch {
                ElecCredentialBus.revision.collect { version ->
                    if (version != credentialRevision) {
                        loadElectricity(force = false)
                        credentialRevision = version
                    }
                }
            }
            readOnIo(ServiceLocator::electricityRepository) { historyUpdates }.collect { version ->
                if (version == historyRevision) return@collect
                val generation = electricityGeneration
                val fresh = runCatching { readOnIo(ServiceLocator::electricityRepository) { load(localOnly = true) } }
                    .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                    .getOrNull()
                if (fresh == null || !fresh.available || generation != electricityGeneration) return@collect
                historyRevision = version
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

    private var visible = emptyList<OverviewItem>()
    private var batches = 0

    /** Load newly visible cards and reconcile room changes made on the detail screen. */
    fun onScreenShown(items: List<OverviewItem>) {
        if (!current()) return
        val previous = visible
        visible = items.filter(modules.current::allows)
        val added = visible - previous.toSet()
        if (OverviewItem.Schedule in visible || OverviewItem.Clock in visible) {
            val termChanged = AcademicTerm.current(scheduleDay) != AcademicTerm.current()
            schoolRules = null
            schoolRulesFailed = false
            clearSchedule()
            scheduleObserver = observeSchedule(
                OverviewItem.Schedule in visible && (OverviewItem.Schedule in added || termChanged),
            )
        }
        if (OverviewItem.Electricity in visible) {
            // Admission has already migrated and warmed this preference on IO.
            val room = ServiceLocator.electricityRoom
            val changed = room != _uiState.value.roomNo
            if (changed || OverviewItem.Electricity in added) credentialRevision = ElecCredentialBus.revision.value
            electricityObserver = observeElectricity()
            if (changed) {
                electricityGeneration++
                clearPreviousRoom(room)
                if (OverviewItem.Electricity !in added) {
                    viewModelScope.launchFor(modules, Builtin.Electricity) { loadElectricity(force = false) }
                }
            }
        }
        val other = added - setOf(OverviewItem.Schedule, OverviewItem.Clock)
        if (other.isNotEmpty()) loadAll(other, force = false)
    }

    // Keep the loaded set across tab switches. StateFlow replays just the latest revision
    // on resume, so background updates do not force a full network refresh on each visit.
    fun onScreenHidden() {
        scheduleRequest++
        scheduleObserver?.cancel()
        scheduleObserver = null
        electricityObserver?.cancel()
        electricityObserver = null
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
                    if (OverviewItem.Schedule in items || OverviewItem.Clock in items) {
                        launchFor(modules, Builtin.ScheduleData) {
                            loadSchedule(refresh = OverviewItem.Schedule in items)
                        }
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

    private fun clearSchedule() {
        scheduleRequest++
        scheduleDay = LocalDate.now(campusTimeZone)
        snapshots = emptyMap()
        scheduleFailure = null
        dayAvailable = false
        _uiState.update {
            it.copy(
                semester = null, todayCourses = emptyList(), tomorrowCourses = emptyList(),
                todayTitle = "", todayDetail = "", adjacentTerm = false, adjacentUpdatedAt = null,
                todayOrigin = null, tomorrowOrigin = null,
                scheduleUpdatedAt = 0L, scheduleError = null, scheduleFromCache = false,
                scheduleRulesUnavailable = false, tomorrowRulesUnavailable = false, tomorrowRulesLoading = false,
            )
        }
    }

    /** Read both days under one source revision. A hidden tab or newer request supersedes this read. */
    private suspend fun loadSchedule(refresh: Boolean) {
        val request = ++scheduleRequest
        // A publication while reading the first cache must not supersede a user's online refresh.
        if (refresh) refreshingSchedule = request
        try {
            readSchedule(request, refresh)
        } finally {
            if (refreshingSchedule == request) refreshingSchedule = null
        }
    }

    private suspend fun readSchedule(request: Long, refresh: Boolean) {
        val today = scheduleDay
        val term = AcademicTerm.current(today)
        val host = readOnIo(schedules) { this }
        val version = host.sourceChanges.value
        fun active() = request == scheduleRequest && current() && version == host.sourceChanges.value
        if (!active()) return
        val days = if (OverviewItem.Schedule in visible) listOf(today, today.plusDays(1)) else listOf(today)
        scheduleTerms = days.flatMap { listOfNotNull(AcademicTerm.current(it), adjacentTerm(it)) }.toSet()
        var written = host.schoolWrites.value
        val loaded = linkedMapOf<AcademicTerm, ScheduleLoadResult>()
        val attempted = mutableSetOf<AcademicTerm>()
        var failure: String? = null
        suspend fun cached(key: AcademicTerm) {
            if (!attempted.add(key) || !active()) return
            try {
                host.loadCached(key)?.let { loaded[key] = it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (key == term) failure = ErrorMessages.friendly(error) ?: "未能读取课表，请刷新重试"
            }
        }

        suspend fun readNeighbours() {
            for (date in days) {
                val other = adjacentTerm(date) ?: continue
                val index = loaded[AcademicTerm.current(date)]?.schedule
                if (index == null || index.semester.weekOf(date) !in 1..index.totalWeeks) cached(other)
            }
        }

        // While this request owns publication, reconcile any term that changed after its read.
        suspend fun reconcile(skip: AcademicTerm? = null) {
            while (active()) {
                val previous = written
                written = host.schoolWrites.value
                if (previous === written) break
                for (key in scheduleTerms) {
                    if (key == skip || !written.changedSince(previous, key)) continue
                    attempted.remove(key)
                    cached(key)
                }
            }
        }

        for (date in days) cached(AcademicTerm.current(date))
        readNeighbours()
        reconcile()
        if (!active()) return
        snapshots = loaded.toMap()
        scheduleVersion = version.version
        scheduleFailure = failure ?: if (refresh) null else "暂无缓存课表，请刷新重试"
        val origin = projectSchedule()
        if (!refresh || !active()) return
        if (schoolRulesFailed && (origin == null || loaded.values.any { it.origin == ScheduleOrigin.SCHOOL })) {
            host.retryRules()
        }
        // A local calendar can already cover today before the nominal term has started.
        if (origin != null && origin != ScheduleOrigin.SCHOOL) return
        try {
            loaded[term] = host.refresh(term, version)
            readNeighbours()
            failure = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure = ErrorMessages.friendly(error) ?: "课表加载失败，请刷新重试"
        }
        reconcile(skip = term)
        if (!active()) return
        snapshots = loaded
        scheduleFailure = failure
        projectSchedule()
    }

    /** School rules can fail independently of a local calendar on the other side of a term boundary. */
    private fun projectSchedule(): ScheduleOrigin? {
        val window = ScheduleWindow(snapshots.mapValues { ScheduleProjection(it.value, schoolRules.orEmpty()) })
        val today = scheduleDay
        val tomorrow = today.plusDays(1)
        val term = window.termFor(today)
        val result = snapshots[term]
        val day = window[today]
        val next = window[tomorrow]
        val adjacent = window.termFor(tomorrow) != term
        val waiting = day?.origin == ScheduleOrigin.SCHOOL && schoolRules == null
        val waitingNext = next?.origin == ScheduleOrigin.SCHOOL && schoolRules == null
        val error = when {
            result == null -> scheduleFailure
            result.fromCache -> null
            else -> result.error
        }
        dayAvailable = day != null && !waiting && OverviewItem.Schedule in visible
        _uiState.update {
            it.copy(
                semester = day?.schedule?.semester,
                scheduleError = error,
                scheduleFromCache = result?.fromCache == true,
                todayOrigin = day?.origin, tomorrowOrigin = next?.origin,
                scheduleUpdatedAt = day?.updatedAt ?: 0L,
                todayCourses = if (dayAvailable) day?.entriesOn(today).orEmpty() else emptyList(),
                tomorrowCourses = if (waitingNext || OverviewItem.Schedule !in visible) emptyList()
                    else next?.entriesOn(tomorrow).orEmpty(),
                adjacentTerm = adjacent,
                adjacentUpdatedAt = if (adjacent) next?.updatedAt else null,
                todayTitle = if (error == null) "" else "今日课表",
                todayDetail = "",
                scheduleRulesUnavailable = waiting && schoolRulesFailed,
                tomorrowRulesUnavailable = waitingNext && schoolRulesFailed,
                tomorrowRulesLoading = waitingNext && !schoolRulesFailed,
            )
        }
        updateToday()
        return day?.origin
    }

    private fun clearPreviousRoom(room: String) {
        _uiState.update {
            it.copy(
                roomNo = room, electricityAvailable = false, remainingKwh = 0.0, yesterdayUsage = null,
                powerDate = "", estimatedDays = null, electricityError = null,
            )
        }
    }

    private suspend fun loadElectricity(force: Boolean) {
        val generation = ++electricityGeneration
        // The module may have been disabled during admission. Bind only after migration.
        val room = readOnIo(ServiceLocator::electricityRepository) { readRoomNo() }
        fun isCurrent() = generation == electricityGeneration && room == ServiceLocator.electricityRoom
        if (!isCurrent()) return
        if (_uiState.value.roomNo != room) clearPreviousRoom(room)
        // 秒开：先渲染本地缓存，避免概览卡先显示「暂无用电数据」
        if (!_uiState.value.electricityAvailable) {
            runCatching { readOnIo(ServiceLocator::electricityRepository) { load(forceRefresh = false, localOnly = true) } }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                .onSuccess { data ->
                    if (data.available && data.roomId == room && isCurrent()) {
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
        runCatching { readOnIo(ServiceLocator::electricityRepository) { load(force) } }
            .onSuccess { data ->
                if (!isCurrent() || (data.available && data.roomId != room)) return@onSuccess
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
        runCatching { readOnIo(ServiceLocator::cardRepository) { load(force, overview = true) } }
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
        runCatching { readOnIo(ServiceLocator::authRepository) { refreshUser(accountGeneration) } }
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
        if (!current() || !modules.current.enabled(Builtin.ScheduleData)) return
        if (OverviewItem.Schedule !in visible && OverviewItem.Clock !in visible) return
        val today = LocalDate.now(campusTimeZone)
        if (today != scheduleDay) {
            val termChanged = AcademicTerm.current(scheduleDay) != AcademicTerm.current(today)
            clearSchedule()
            if (termChanged && OverviewItem.Schedule in visible) loadAll(listOf(OverviewItem.Schedule), force = false)
            else viewModelScope.launchFor(modules, Builtin.ScheduleData) { loadSchedule(refresh = false) }
        } else updateToday()
    }

    private fun updateToday() {
        if (!dayAvailable) return
        val now = LocalDateTime.now(campusTimeZone)
        val todays = _uiState.value.todayCourses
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
