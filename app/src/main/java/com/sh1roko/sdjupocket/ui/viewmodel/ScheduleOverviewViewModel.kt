package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.ScheduleWindow
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.data.repository.ErrorMessages
import com.sh1roko.sdjupocket.data.repository.ScheduleRevisions
import com.sh1roko.sdjupocket.data.repository.UnreadableCalendar
import com.sh1roko.sdjupocket.di.ScheduleHost
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.features.schedule.ScheduleDays
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

internal data class CourseDay(
    val entries: List<ScheduleEntry> = emptyList(),
    val origin: ScheduleOrigin? = null,
    val cachedAt: Long? = null,
    val error: String? = null,
)

internal data class CourseDays(
    val days: Map<LocalDate, CourseDay> = emptyMap(),
    val calendar: Semester? = null,
    private val dates: ScheduleDays? = null,
    private val sources: ScheduleRevisions = ScheduleRevisions.Empty,
    private val rules: Long? = null,
) {
    // A paused window need not have collected the change that retired this projection.
    fun current(today: LocalDate, selection: ScheduleRevisions, ruleVersion: Long): Boolean =
        dates != null && today == dates.today && (rules == null || rules == ruleVersion) &&
            dates.terms.none { selection.changedSince(sources, it) }
}

/** The data module owns one overview feed per signed-in window. No week pager or editor is created. */
internal class ScheduleOverviewViewModel internal constructor(private val host: ScheduleHost) : ViewModel() {
    constructor() : this(ServiceLocator.schedule)

    private val content = MutableStateFlow(CourseDays())
    val state = content.asStateFlow()

    fun visible(value: CourseDays, today: LocalDate): CourseDays? = value.takeIf {
        host.current() && it.current(today, host.sourceChanges.value, host.ruleChanges.value)
    }

    private val loading = MutableStateFlow(false)
    val refreshing = loading.asStateFlow()

    // A paused subscription can restart without losing a completed fetch or retrying a failed one.
    private data class Attempt(
        val selection: ScheduleRevisions.Change?,
        val document: ScheduleRevisions.Change?,
        val online: Boolean = false,
        val error: String? = null,
    )
    private val attempts = mutableMapOf<AcademicTerm, Attempt>()
    private var current: Visit? = null

    suspend fun observe(days: ScheduleDays) = coroutineScope {
        val visit = Visit(days, this)
        current = visit
        loading.value = false
        try {
            visit.observe()
        } finally {
            if (current === visit) {
                current = null
                loading.value = false
            }
        }
    }

    fun refreshIf(stillAllowed: () -> Boolean) {
        if (host.current() && stillAllowed()) current?.request(stillAllowed)
    }

    private class Manual(val issued: ScheduleRevisions, val allowed: () -> Boolean)

    /** Re-project on publication, even if a different semester is still waiting for the network. */
    private inner class Visit(private val dates: ScheduleDays, private val scope: CoroutineScope) {
        private val initial = host.sourceChanges.value
        private var written = host.schoolWrites.value
        private var sources = initial
        private var first = true
        private val pending = mutableSetOf<AcademicTerm>()
        private var manual: Manual? = null
        private val redraw = MutableStateFlow(0L)

        fun request(allowed: () -> Boolean) {
            if (pending.isNotEmpty()) return
            manual = Manual(host.sourceChanges.value, allowed)
            redraw.value++
        }

        suspend fun observe() {
            attempts.keys.retainAll(dates.terms)
            combine(host.sourceChanges, host.schoolWrites, host.ruleChanges, redraw) { _, _, _, _ -> Unit }
                .collect { read() }
        }

        private suspend fun read() {
            if (current !== this || !host.current()) return
            val selection = host.sourceChanges.value
            val documents = host.schoolWrites.value
            val rules = host.ruleChanges.value
            if (!content.value.current(dates.today, selection, rules)) content.value = CourseDays()
            for (term in dates.terms) {
                if (selection.changedSince(sources, term)) {
                    // A switch or restored archive owns its first display. Never turn it into a refresh.
                    attempts.remove(term)
                } else if (documents.changedSince(written, term)) {
                    attempts[term] = Attempt(selection[term], documents[term], online = true)
                }
            }
            sources = selection
            written = documents
            val window = try {
                host.localWindow(dates.first, dates.includeTomorrow)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            scope.ensureActive()
            if (current !== this || !host.current() || host.sourceChanges.value !== selection ||
                host.schoolWrites.value !== documents || host.ruleChanges.value != rules
            ) return

            val explicit = manual
            manual = null
            if (window == null) {
                content.value = CourseDays(
                    dates.cards.associateWith { rulesError() }, dates = dates, sources = selection, rules = rules,
                )
                if (explicit != null) host.retryRules()
                first = false
                return
            }
            if (first || explicit != null) {
                val issued = explicit?.issued ?: initial
                for (term in dates.schoolTerms(window)) {
                    if (selection.changedSince(issued, term)) continue
                    if (explicit == null) {
                        if (host.keepRestoredOverview(term)) {
                            attempts[term] = Attempt(selection[term], documents[term])
                            continue
                        }
                        if (attempts[term]?.let { it.selection === selection[term] } == true) continue
                    }
                    if (explicit == null || explicit.allowed()) fetch(term, issued)
                }
            }
            first = false
            val cards = buildMap {
                for (date in dates.cards) day(window, date)?.let { put(date, it) }
            }
            val schoolRules = rules.takeIf {
                (dates.cards + dates.first).any { date ->
                    window.rulesUnavailable(date) || window[date]?.origin == ScheduleOrigin.SCHOOL
                }
            }
            content.value = CourseDays(
                cards, if (dates.clockWeek) window[dates.today]?.calendar else null, dates, selection, schoolRules,
            )
        }

        private fun fetch(term: AcademicTerm, issued: ScheduleRevisions) {
            if (!pending.add(term)) return
            loading.value = true
            scope.launch {
                try {
                    val result = host.refresh(term, issued)
                    ensureActive()
                    if (current === this@Visit && !host.sourceChanges.value.changedSince(issued, term)) {
                        attempts[term] = Attempt(issued[term], host.schoolWrites.value[term], !result.fromCache)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (current === this@Visit && !host.sourceChanges.value.changedSince(issued, term)) {
                        val message = if (error is UnreadableCalendar) error.message else ErrorMessages.friendly(error)
                        attempts[term] = Attempt(issued[term], host.schoolWrites.value[term],
                            error = message ?: "课表加载失败，请刷新重试")
                    }
                } finally {
                    pending.remove(term)
                    if (current === this@Visit) {
                        loading.value = pending.isNotEmpty()
                        redraw.value++
                    }
                }
            }
        }

        private fun rulesError() = CourseDay(error = "课程规则读取失败，请刷新重试")

        /** Null means loading. An empty list with a known origin is a real day without classes. */
        private fun day(window: ScheduleWindow, date: LocalDate): CourseDay? {
            if (window.rulesUnavailable(date)) return rulesError()
            val term = window.termFor(date)
            val result = attempts[term]?.takeIf {
                it.selection === sources[term] && it.document === written[term]
            }
            val projected = window[date]
            if (projected == null) {
                if (term in pending) return null
                return CourseDay(error = result?.error ?: "暂无缓存课表，请刷新重试")
            }
            return CourseDay(
                entries = projected.entriesOn(date),
                origin = projected.origin,
                cachedAt = projected.updatedAt.takeIf { projected.origin == ScheduleOrigin.SCHOOL && result?.online != true },
            )
        }
    }
}
