package com.sh1roko.sdjupocket.ui.viewmodel

import com.sh1roko.sdjupocket.data.repository.ScheduleRevisions
import com.sh1roko.sdjupocket.di.ScheduleHost
import com.sh1roko.sdjupocket.data.repository.ScheduleSourceProblem
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.repository.SourceEdit
import com.sh1roko.sdjupocket.data.repository.LocalSnapshot
import com.sh1roko.sdjupocket.platform.api.overlapFlags
import com.sh1roko.sdjupocket.features.schedule.IcsImport
import com.sh1roko.sdjupocket.features.schedule.IcsPreview
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.local.ScheduleRuleEdit
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import com.sh1roko.sdjupocket.data.model.ScheduleProjection
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleRules
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.di.ServiceLocator
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Distinct selections stay distinct even when a frame coalesces week 1 → 2 → 1. */
class ScheduleWeekRequest internal constructor(val week: Int)

data class ScheduleUiState(
    val locating: Boolean = false,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
    val needsSource: Boolean = false,
    val schedule: ScheduleIndex = ScheduleIndex.Empty,
    val rules: ScheduleRules = ScheduleRules.Empty,
    val rulesReady: Boolean = false,
    val rulesError: String? = null,
    val weekRequest: ScheduleWeekRequest? = null,
    val term: AcademicTerm = schedule.calendar.current(LocalDate.now(schedule.calendar.zone)),
    val origin: ScheduleOrigin = ScheduleOrigin.SCHOOL,
    val sourceRevision: Long = 0L,
    val cachedTermKeys: List<String> = emptyList(),
    /** 当前展示内容的缓存时间（毫秒） */
    val updatedAt: Long = 0L,
    /** 是否展示的是本地缓存（离线数据） */
    val fromCache: Boolean = false,
    val combined: ScheduleLoadResult? = null,
) {
    val origins get() = combined?.origins ?: listOf(origin)
    val includesSchool get() = combined?.includesSchool ?: (origin == ScheduleOrigin.SCHOOL)
    val hasSchoolData get() = combined?.hasSchoolData ?: (origin == ScheduleOrigin.SCHOOL)
    val layers get() = rules.merged?.layers.orEmpty()
    fun mergedOn(date: LocalDate) = rules.merged?.mergedOn(date).orEmpty()

    /** Rule editors work in the selected layer's own calendar, retaining the shared revision guard. */
    fun forSource(origin: ScheduleOrigin): ScheduleUiState? {
        if (combined == null) return takeIf { it.origin == origin }
        val layer = layers.firstOrNull { it.origin == origin } ?: return null
        return copy(origin = origin, schedule = layer.schedule, rules = layer.rules, combined = null,
            updatedAt = layer.updatedAt, weekRequest = null)
    }

    val calendar get() = schedule.calendar
    val requestedWeek: Int? get() = weekRequest?.week
    val semester: Semester get() = schedule.semester
    val totalWeeks get() = maxOf(schedule.totalWeeks, rules.lastWeek)

    internal fun weekToOpen(date: LocalDate): Int? = if (!loaded || !rulesReady) null
        else semester.weekOf(date).takeIf { it in 1..totalWeeks } ?: if (refreshing) null else 1

    // A previously composed pager can run after a calendar choice or a new term has arrived.
    internal fun weekForPager(renderedTerm: AcademicTerm, request: ScheduleWeekRequest, pageCount: Int): Int? {
        if (locating || !loaded || !rulesReady || term != renderedTerm || weekRequest !== request || totalWeeks != pageCount) {
            return null
        }
        return request.week.coerceIn(1, totalWeeks)
    }

    internal fun retainedWeek(previous: ScheduleUiState, visibleWeek: Int): Int? {
        if (!previous.loaded || !previous.rulesReady || previous.term != term || previous.origins != origins ||
            previous.semester.firstMonday != semester.firstMonday) return null
        return (previous.requestedWeek ?: visibleWeek).coerceIn(1, totalWeeks)
    }
}

/**
 * 课表 MVVM（M7 离线可用）：
 * - 打开页面先用 SQLite 缓存秒开（无论多旧）；
 * - 随后后台刷新，成功静默替换；失败保留缓存并显示「离线数据 · 更新于 xx」；
 * - 会话过期由 SessionManager 静默续期，用户无感。
 */
class ScheduleViewModel internal constructor(
    private val schedule: ScheduleHost,
    private val window: WindowTerm = WindowTerm(),
) : ViewModel() {
    // Local to this saved task. A different window may legitimately change the account default.
    internal class WindowTerm(var selected: AcademicTerm? = null)

    constructor() : this(ServiceLocator.schedule)

    internal val calendar = schedule.calendar
    internal val sourceChanges get() = schedule.sourceChanges
    internal val schoolWrites get() = schedule.schoolWrites
    internal val ruleChanges get() = schedule.ruleChanges
    private fun emptyIndex(term: AcademicTerm) = ScheduleIndex.Builder(calendar.suggested(term), calendar).build()
    private val editor = schedule.Editor()
    private val restoredTerms = ScheduleRevisions.RestoredTerms()
    private var pendingRestore: ScheduleRevisions? = null
    private val _uiState = MutableStateFlow(
        run {
            val term = window.selected?.takeIf(calendar::supports)
                ?: schedule.selectedTerm().takeIf(calendar::supports)
                ?: calendar.current(LocalDate.now(calendar.zone))
            window.selected = term
            ScheduleUiState(term = term, schedule = emptyIndex(term))
        },
    )
    val uiState: StateFlow<ScheduleUiState> = _uiState.asStateFlow()
    private var ruleRead: ScheduleHost.RuleRead? = null
    private val currentRules get() = ruleRead?.takeIf { it.version == schedule.ruleChanges.value }
    private val schoolRuleError get() = currentRules?.takeIf { it.rows == null }?.let { "未能读取课程规则，请重试" }
    private var request: Job? = null
    var visibleWeek by mutableIntStateOf(1)
        private set

    private var opened = false
    private var saveChoice: ((AcademicTerm) -> Unit)? = null

    /** A date shortcut resolves its own semester before any fetch of the saved term. */
    internal fun openSelected() {
        if (opened) return
        opened = true
        load()
    }

    internal suspend fun saveRule(
        rule: ScheduleRule, original: ScheduleRule?, remove: Boolean, state: ScheduleUiState,
    ) {
        check(state.loaded && state.rulesReady && rule.term == state.semester.firstMonday.toString())
        check(state.term == _uiState.value.term)
        editor.save(state.term, state.origin, state.sourceRevision, ScheduleRuleEdit(original, rule, remove))
    }

    private fun checkTerm(term: AcademicTerm) {
        if (!schedule.current()) throw CancellationException()
        require(term == _uiState.value.term) { "学期已切换，请重新打开课表来源" }
    }

    internal suspend fun sources(term: AcademicTerm): ScheduleSources {
        checkTerm(term)
        val result = editor.inventory(term).describe(term, calendar)
        checkTerm(term)
        return result
    }

    internal suspend fun previewIcs(term: AcademicTerm, uri: android.net.Uri, semester: Semester): IcsPreview {
        checkTerm(term)
        require(calendar.containsStart(term, semester.firstMonday) && semester.teachingWeeks <= 30)
        val preview = withContext(Dispatchers.IO) {
            val text = readCalendarFile { ServiceLocator.openCalendar(uri) }
            IcsImport.parse(text, semester, calendar)
        }
        checkTerm(term)
        return preview
    }

    private suspend fun updateSources(before: ScheduleSources, edit: SourceEdit) {
        checkTerm(before.term)
        require(sourceChanges.value[before.term] === before.change) { "本学期的来源已变更，请重新读取" }
        editor.changeSources(before.term, before.revision, edit)
    }

    internal suspend fun resetUnreadable(term: AcademicTerm, revision: Long) {
        checkTerm(term)
        editor.resetUnreadable(term, revision)
    }

    internal suspend fun selectSource(before: ScheduleSources, origin: ScheduleOrigin) =
        updateSources(before, SourceEdit.Select(origin))

    internal suspend fun setSources(before: ScheduleSources, order: List<ScheduleOrigin>, preview: ScheduleMergePreview) {
        checkTerm(before.term)
        val edit = SourceEdit.Arrange(order.toList())
        editor.changeSources(before.term, before.revision, edit) {
            require(sourceChanges.value[before.term] === before.change &&
                (ScheduleOrigin.SCHOOL !in edit.order || schoolWrites.value[before.term] === preview.publication) &&
                (preview.rulesVersion == null || preview.rulesVersion == ruleChanges.value)) {
                "课程已更新，请重新预览"
            }
        }
    }

    internal suspend fun previewSources(before: ScheduleSources, order: List<ScheduleOrigin>): ScheduleMergePreview {
        val term = before.term
        checkTerm(term)
        val selection = order.toList()
        val publication = schedule.schoolWrites.value[term]
        val inventory = editor.inventory(term)
        require(inventory.change === before.change && inventory.revision == before.revision) {
            "本学期的来源已变更，请重新读取"
        }
        val needsRules = ScheduleOrigin.SCHOOL in selection && inventory.school != null
        val read = if (needsRules) currentRules?.takeIf { it.rows != null } ?: schedule.rules.first() else null
        if (needsRules && read?.rows == null) throw IllegalArgumentException("未能读取课程规则，请重试")
        val preview = withContext(Dispatchers.Default) {
            val data = inventory.providers.apply(inventory.data, SourceEdit.Arrange(selection))
            val snapshot = LocalSnapshot(before.revision, data, calendar, inventory.providers)
            val missing = if (snapshot.includesSchool && inventory.school == null) listOf(ScheduleOrigin.SCHOOL)
                else emptyList()
            val loaded = snapshot.compose(inventory.school?.let { ScheduleLoadResult(it, 0L, true) })
                ?: return@withContext ScheduleMergePreview(0, 0, 0, missing, publication, read?.version)
            val view = ScheduleProjection(loaded, read?.rows.orEmpty())
            var total = 0
            var duplicates = 0
            var conflicts = 0
            for (week in 1..view.calendar.teachingWeeks) {
                ensureActive()
                for (date in view.calendar.datesOf(week)) {
                    val lessons = view.rules.merged?.mergedOn(date)
                    if (lessons == null) {
                        val entries = view.entriesOn(date)
                        total += entries.size
                        conflicts += entries.overlapFlags({ it.startTime }, { it.endTime }).count { it }
                    } else for (lesson in lessons) {
                        total++
                        duplicates += lesson.originals.size - 1
                        if (lesson.conflict) conflicts++
                    }
                }
            }
            ScheduleMergePreview(total, duplicates, conflicts, missing, publication, read?.version)
        }
        checkTerm(term)
        require(sourceChanges.value[term] === before.change &&
            (ScheduleOrigin.SCHOOL !in selection || schedule.schoolWrites.value[term] === publication) &&
            (read == null || read.version == schedule.ruleChanges.value)) { "课程已更新，请重新预览" }
        return preview
    }

    internal suspend fun createManual(before: ScheduleSources, semester: Semester) =
        updateSources(before, SourceEdit.CreateManual(semester))

    internal suspend fun importIcs(before: ScheduleSources, semester: Semester, preview: IcsPreview) =
        updateSources(before, SourceEdit.Import(semester, preview.lessons))

    internal suspend fun removeSource(before: ScheduleSources, origin: ScheduleOrigin) =
        updateSources(before, SourceEdit.Remove(origin))

    init {
        viewModelScope.launch {
            schedule.rules.collect { read ->
                if (read.version != schedule.ruleChanges.value) return@collect
                ruleRead = read
                val rows = read.rows
                val state = _uiState.value
                if (state.needsSource || !state.hasSchoolData) return@collect
                if (rows == null && state.combined == null) {
                    _uiState.value = state.copy(
                        rulesReady = false, rules = ScheduleRules.Empty, rulesError = schoolRuleError,
                    )
                    return@collect
                }
                val rules = try {
                    state.combined?.let { ScheduleProjection(it, rows).rules } ?: ScheduleRules(checkNotNull(rows), state.semester, calendar)
                } catch (problem: ScheduleSourceProblem) {
                    _uiState.value = state.copy(loaded = false, rulesReady = false, needsSource = true, error = problem.message)
                    return@collect
                }
                val next = state.copy(rules = rules, rulesReady = true, rulesError = schoolRuleError)
                _uiState.value = if (state.rulesReady && pendingDate == null) next else resolveWeek(next)
                confirmRestore()
            }
        }
        var seen = schedule.sourceChanges.value
        viewModelScope.launch {
            schedule.sourceChanges.collect { revision ->
                val term = _uiState.value.term
                val changed = revision.changedSince(seen, term)
                seen = revision
                val change = revision[term] ?: return@collect
                if (!changed || !opened || !schedule.current()) return@collect
                request?.cancel()
                if (_uiState.value.locating) {
                    _uiState.update { it.copy(loaded = false, refreshing = false) }
                    return@collect
                }
                _uiState.update { it.copy(refreshing = false) }
                load(if (change.restored) Load.Restore else Load.Switch)
            }
        }
        var written = schedule.schoolWrites.value
        viewModelScope.launch {
            schedule.schoolWrites.collect { revision ->
                val term = _uiState.value.term
                val changed = revision.changedSince(written, term)
                written = revision
                if (changed && opened) syncPublication(term, revision)
            }
        }
        viewModelScope.launch {
            // A restore may add older semesters without changing the currently visible one.
            schedule.sourceChanges.collectLatest {
                val keys = try {
                    schedule.cachedTermKeys()
                } catch (_: android.database.sqlite.SQLiteException) {
                    return@collectLatest
                }
                _uiState.update { it.copy(cachedTermKeys = keys) }
            }
        }
    }

    /** Also recover an empty error page after another window successfully fetched its term. */
    private suspend fun syncPublication(term: AcademicTerm, published: ScheduleRevisions) {
        val source = schedule.sourceChanges.value
        val state = uiState.first { it.term != term || !it.refreshing }
        if (state.term != term || !state.includesSchool || !schedule.current()) return
        val latest = try {
            schedule.loadCached(term)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return
        val current = _uiState.value
        if (current.term != term || current.refreshing || !current.includesSchool ||
            (current.loaded && latest.origins != current.origins) || schedule.sourceChanges.value.changedSince(source, term) ||
            schedule.schoolWrites.value.changedSince(published, term) ||
            (current.loaded && current.sourceRevision != latest.sourceRevision)
        ) return
        // Ignore the echo of this page's own refresh. Keep its week, selection and online status.
        if (!current.loaded || latest.updatedAt != current.updatedAt || (current.combined == null && latest.schedule !== current.schedule)) {
            apply(term, latest.copy(fromCache = false), refreshing = false)
        }
    }

    fun requestWeek(week: Int) {
        if (_uiState.value.locating) return
        cancelDate()
        if (_uiState.value.loaded) {
            saveChoice = null
            val remember = editor.chooseTerm() ?: return
            val term = _uiState.value.term
            viewModelScope.launch { remember(term) }
        }
        _uiState.update { it.copy(weekRequest = ScheduleWeekRequest(week)) }
    }

    private fun cancelDate() {
        dateLookup?.cancel()
        pendingDate = null
        if (_uiState.value.locating) _uiState.update { it.copy(locating = false) }
    }

    internal fun onPageChanged(renderedTerm: AcademicTerm, count: Int, page: Int?) {
        val current = _uiState.value
        if (current.locating || !current.loaded || current.term != renderedTerm || count != current.totalWeeks ||
            current.weekRequest != null
        ) return
        if (page == null) cancelDate() else if (page in 0 until count) visibleWeek = page + 1
    }

    internal fun takeWeekRequest(term: AcademicTerm, request: ScheduleWeekRequest, pageCount: Int): Int? {
        while (true) {
            val current = _uiState.value
            val target = current.weekForPager(term, request, pageCount) ?: return null
            if (_uiState.compareAndSet(current, current.copy(weekRequest = null))) {
                visibleWeek = target
                return target
            }
        }
    }

    private var pendingDate: LocalDate? = null
    private var dateLookup: Job? = null

    // A short cached calendar or late hide/add rules must not consume a date request as week 1.
    private fun resolveWeek(state: ScheduleUiState): ScheduleUiState {
        if (state.locating || !state.loaded || !state.rulesReady) return state
        val date = pendingDate ?: LocalDate.now(calendar.zone)
        val week = state.weekToOpen(date)
        if (week == null) {
            pendingDate = date
            return state
        }
        // Even a cache covering the target may have a different first Monday. A manual
        // page turn or calendar choice cancels this intent before the online reply.
        if (!state.refreshing) pendingDate = null
        visibleWeek = week
        return state.copy(weekRequest = ScheduleWeekRequest(week))
    }

    fun showDate(date: LocalDate) {
        val choice = editor.chooseTerm() ?: return
        cancelDate()
        opened = true
        saveChoice = null
        _uiState.update { it.copy(locating = true) }
        dateLookup = viewModelScope.launch {
            val target = if (calendar.adjacent(date).isEmpty()) calendar.current(date) else try {
                schedule.localWindow(date, includeTomorrow = false).termFor(date)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                calendar.current(date)
            }
            ensureActive()
            saveChoice = choice
            pendingDate = date
            val state = _uiState.value.copy(locating = false)
            _uiState.value = state
            when {
                target != state.term -> changeTerm(target)
                state.loaded -> {
                    rememberChoice(target)
                    _uiState.value = resolveWeek(state)
                }
                else -> load()
            }
        }
    }

    fun selectTerm(term: AcademicTerm) {
        if (!calendar.supports(term)) return
        val choice = editor.chooseTerm() ?: return
        cancelDate()
        opened = true
        saveChoice = choice
        if (term != _uiState.value.term) changeTerm(term)
        else if (_uiState.value.loaded) viewModelScope.launch { rememberChoice(term) }
        else load()
    }

    private fun rememberChoice(term: AcademicTerm) {
        val choice = saveChoice ?: return
        saveChoice = null
        choice(term)
    }

    private fun changeTerm(term: AcademicTerm) {
        if (term == _uiState.value.term) return
        request?.cancel()
        visibleWeek = 1
        window.selected = term
        pendingRestore = null
        _uiState.value = ScheduleUiState(
            term = term, schedule = emptyIndex(term), rulesReady = currentRules?.rows != null, rulesError = schoolRuleError,
            cachedTermKeys = _uiState.value.cachedTermKeys,
        )
        load()
    }

    // A cached school calendar cannot be displayed until its hide rules are available.
    // Either half may arrive first. A changed origin or semester retires the pending read.
    private fun confirmRestore() {
        val issued = pendingRestore ?: return
        val state = _uiState.value
        if (!state.loaded || !state.rulesReady) return
        if (state.hasSchoolData && currentRules?.rows == null) return
        pendingRestore = null
        if (!schedule.sourceChanges.value.changedSince(issued, state.term)) {
            restoredTerms.markShown(issued, state.term)
        }
    }

    private enum class Load { Open, Refresh, Switch, Restore }

    fun load(forceRefresh: Boolean = false) {
        opened = true
        val state = _uiState.value
        if (state.locating || state.refreshing) return
        load(if (forceRefresh) Load.Refresh else Load.Open)
    }

    private fun load(mode: Load) {
        val start = _uiState.value
        if (start.rulesError != null) schedule.retryRules()
        if (start.refreshing) return
        val term = start.term
        val issued = schedule.sourceChanges.value
        val restored = mode == Load.Restore ||
            (mode == Load.Open && restoredTerms.pending(issued, term))
        request = viewModelScope.launch {
            _uiState.update { it.copy(refreshing = true, loading = !it.loaded, error = null, needsSource = false) }
            fun sourceProblem(error: ScheduleSourceProblem) {
                if (!schedule.current() || _uiState.value.term != term || sourceChanges.value.changedSince(issued, term)) return
                pendingRestore = null
                _uiState.value = ScheduleUiState(
                    term = term, schedule = emptyIndex(term), cachedTermKeys = _uiState.value.cachedTermKeys,
                    error = error.message, needsSource = true, rulesReady = true,
                )
            }
            val sourceChanged = restored || mode == Load.Switch
            if (sourceChanged || (mode == Load.Open && !start.loaded)) {
                val cached = try {
                    schedule.loadCached(term)
                } catch (problem: ScheduleSourceProblem) {
                    ensureActive()
                    sourceProblem(problem)
                    return@launch
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                ensureActive()
                if (_uiState.value.term != term || schedule.sourceChanges.value.changedSince(issued, term)) return@launch
                if (cached != null) {
                    // Updating local rules, reordering or removing a layer must not issue another school request.
                    val refresh = cached.includesSchool && !restored &&
                        (mode != Load.Switch || !start.loaded || !start.includesSchool)
                    pendingRestore = issued.takeIf { restored }
                    apply(term, cached, refreshing = refresh)
                    confirmRestore()
                    if (!refresh) return@launch
                } else if (sourceChanged) {
                    _uiState.update {
                        ScheduleUiState(
                            term = term, schedule = emptyIndex(term), cachedTermKeys = it.cachedTermKeys,
                            refreshing = !restored, loading = !restored, rulesReady = currentRules?.rows != null, rulesError = schoolRuleError,
                            error = if (restored) "当前来源暂无课表，请刷新重试" else null,
                        )
                    }
                    if (restored) return@launch
                }
            }
            try {
                val result = schedule.refresh(term, issued, automatic = mode == Load.Open)
                ensureActive()
                if (sourceChanges.value.changedSince(issued, term) || !schedule.current()) return@launch
                apply(term, result, refreshing = false)
            } catch (problem: ScheduleSourceProblem) {
                ensureActive()
                sourceProblem(problem)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ensureActive()
                val state = _uiState.value
                if (state.term != term || sourceChanges.value.changedSince(issued, term) || !schedule.current()) return@launch
                val failed = state.copy(
                    loading = false, refreshing = false, fromCache = state.loaded,
                    error = if (state.loaded) null else "未能获取${term.label}课表，请检查网络或确认教务已发布",
                )
                _uiState.value = if (pendingDate != null) resolveWeek(failed) else failed
            }
        }
    }

    private fun apply(term: AcademicTerm, result: ScheduleLoadResult, refreshing: Boolean) {
        val state = _uiState.value
        if (state.term != term) return
        val semester = result.schedule.semester
        val school = result.hasSchoolData
        val rows = currentRules?.rows
        val rules = when {
            school && rows == null && (result.composition == null || schoolRuleError == null) -> ScheduleRules.Empty
            school && result.composition == null && state.combined == null && state.origin == result.origin &&
                state.loaded && state.rulesReady && semester == state.semester -> state.rules
            else -> try {
                ScheduleProjection(result, rows).rules
            } catch (problem: ScheduleSourceProblem) {
                _uiState.value = state.copy(loading = false, refreshing = false, loaded = false, rulesReady = false,
                    needsSource = true, error = problem.message)
                return
            }
        }
        val reset = !state.loaded || state.origins != result.origins || state.semester != semester
        rememberChoice(term)
        val next = state.copy(
            loading = false, refreshing = refreshing, loaded = true, error = result.error, needsSource = false,
            combined = result.takeIf { it.composition != null },
            schedule = result.schedule, updatedAt = result.updatedAt, fromCache = result.fromCache,
            rules = rules, origin = result.origin, sourceRevision = result.sourceRevision,
            rulesReady = !school || rows != null || rules.merged != null, rulesError = if (school) schoolRuleError else null,
        )
        // A background update can extend or shorten the same term after a calendar selection.
        val retained = if (reset && pendingDate == null) next.retainedWeek(state, visibleWeek) else null
        _uiState.value = when {
            pendingDate != null -> resolveWeek(next)
            !reset -> next
            retained != null -> next.copy(weekRequest = ScheduleWeekRequest(retained))
            else -> resolveWeek(next)
        }
    }
}
