package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.data.repository.ScheduleRevisions
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.ScheduleWindow
import com.sh1roko.sdjupocket.data.repository.LocalSchedules
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleRefresh
import com.sh1roko.sdjupocket.data.local.ScheduleRuleEdit
import com.sh1roko.sdjupocket.data.model.ScheduleService
import com.sh1roko.sdjupocket.data.model.ScheduleSource
import com.sh1roko.sdjupocket.data.repository.ScheduleRepository
import com.sh1roko.sdjupocket.features.schedule.ScheduleCapabilities
import com.sh1roko.sdjupocket.features.schedule.ScheduleRegistration
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun scheduleRuntime(source: ScheduleSource, refresh: ScheduleRefresh? = null) =
    assembleModules(buildList {
        add(ScheduleRegistration.reader.module)
        add(provider(ScheduleCapabilities.source) { source })
        if (refresh != null) add(provider(ScheduleCapabilities.refresh) { refresh })
    })

/** Reuse one account graph across the screen, overview, widgets, reminders and plugin projections. */
internal class ScheduleSessions(
    private val session: SessionStore,
    private val modules: ModuleStore,
    private val repository: ScheduleRepository,
) {
    @Volatile private var binding: ScheduleHost? = null

    init {
        session.onIdentityChanged { binding = null }
    }

    @Synchronized fun current(): ScheduleHost =
        binding?.takeIf { it.current() } ?: ScheduleHost(session, modules, repository).also { binding = it }
}

internal class ScheduleHost(
    private val session: SessionStore,
    private val modules: ModuleStore,
    private val repository: ScheduleRepository,
) {
    private val generation = session.generation
    private val owner = session.loginName
    private val activation = modules.current.activation(Builtin.ScheduleData)

    fun current() = owner.isNotBlank() && owner == session.loginName && generation == session.generation &&
        modules.current.let { it.enabled(Builtin.ScheduleData) && it.activation(Builtin.ScheduleData) === activation }

    private fun checkActive() {
        if (!current()) throw CancellationException("课程数据已停用或账号已切换")
    }

    private val source by lazy { repository.Source(owner).also { checkActive() } }

    // Build the graph on the first IO read, never in a ViewModel constructor or during application startup.
    private val account by lazy {
        val parent = session.accounts.scope(generation).coroutineContext.job
        val lifetime = SupervisorJob(parent)
        val refresh = source.refresher(CoroutineScope(lifetime + Dispatchers.IO)) { term ->
            writes.update { it.record(setOf(term.key)) }
        }
        val runtime = scheduleRuntime(source, refresh)
        val handle = runtime.app.child()
        val registration = modules.watch(Builtin.ScheduleData) { lifetime.cancel() }
        lifetime.invokeOnCompletion {
            registration.close()
            CoroutineScope(Dispatchers.Default).launch { runtime.app.close() }
        }
        // Covers disable/re-enable between constructing the source and attaching the listener.
        if (!current()) lifetime.cancel()
        handle
    }

    private suspend fun <T> read(block: suspend ScheduleService.() -> T): T = withContext(Dispatchers.IO) {
        checkActive()
        try {
            val service = account.service(ScheduleRegistration.id, ScheduleRegistration.reader.offer)
            checkActive()
            service.block()
        } finally {
            checkActive()
        }
    }

    suspend fun loadCached(term: AcademicTerm) = read { loadCached(term) }
    // A refresh started on a previous visit may publish after a new overview has read its cache.
    // Keep this independent of sourceChanges, which may itself trigger a foreground refresh.
    private val writes = MutableStateFlow(ScheduleRevisions.Empty)
    val schoolWrites = writes.asStateFlow()

    suspend fun refresh(
        term: AcademicTerm,
        issued: ScheduleRevisions = sourceChanges.value,
        automatic: Boolean = false,
    ) = withContext(ScheduleRevisions.Issued(issued, automatic)) { read { refresh(term) } }

    suspend fun cachedTermKeys() = read { cachedTermKeys() }
    val sourceChanges get() = repository.sourceChanges
    val ruleChanges get() = repository.ruleChanges

    suspend fun localWindow(date: LocalDate, includeTomorrow: Boolean = true) =
        readWindow { localWindow(date, includeTomorrow) }

    suspend fun localWeek(date: LocalDate, includeTomorrow: Boolean) =
        readWindow { localWeek(date, includeTomorrow) }

    /** A source, school document or rule can change halfway through a two-term lookup. */
    private suspend fun readWindow(load: suspend ScheduleService.() -> ScheduleWindow) = read {
        var sources: ScheduleRevisions
        var documents: ScheduleRevisions
        var rules: Long
        var window: ScheduleWindow
        do {
            checkActive()
            sources = sourceChanges.value
            documents = schoolWrites.value
            rules = repository.ruleChanges.value
            window = load()
        } while (sources !== sourceChanges.value || documents !== schoolWrites.value || rules != repository.ruleChanges.value)
        window
    }

    private val retries = MutableStateFlow(0L)
    fun retryRules() = retries.update { it + 1 }

    // A restore may replace both the semester and its hide rules. Never apply the old
    // list to the new document while the database is still delivering the new rules.
    class RuleRead(val version: Long, val rows: List<ScheduleRule>?)

    val rules = repository.ruleChanges.combine(retries) { version, _ ->
        val rows = try {
            read { rules() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        RuleRead(version, rows)
    }.flowOn(Dispatchers.IO)

    // These mutations are deliberately outside the read capability.
    fun selectedTerm() = if (current()) repository.selectedTerm(owner) else AcademicTerm.current()

    // User gestures are ordered on the main thread, before asynchronous date lookup or cache reads.
    private var latestChoice: Any? = null

    // The data graph can outlive a disabled view. Each view must keep its own original admission.
    inner class Editor {
        private val admission = modules.admission(Builtin.ScheduleView)

        private fun view(): ModuleStore.Admission {
            checkActive()
            val token = admission ?: throw CancellationException("课表视图已停用")
            token.commit {}
            return token
        }

        /** Only the most recent explicit choice across all windows may change the next launch. */
        fun chooseTerm(): ((AcademicTerm) -> Unit)? {
            val token = admission ?: return null
            if (!current()) return null
            val choice = Any()
            // A late gesture from a retired window must not supersede a valid pending
            // selection in another window, even if the stale save will itself be rejected.
            try {
                token.commit { latestChoice = choice }
            } catch (_: CancellationException) {
                return null
            }
            return { term ->
                if (latestChoice === choice) source.rememberTerm(view(), term)
            }
        }

        suspend fun inventory(term: AcademicTerm) = withContext(Dispatchers.IO) {
            view()
            source.inventory(term).also { view() }
        }

        suspend fun resetUnreadable(term: AcademicTerm, revision: Long) = withContext(Dispatchers.IO) {
            source.resetUnreadable(view(), term, revision)
            view()
        }

        suspend fun changeSources(term: AcademicTerm, revision: Long, update: (LocalSchedules) -> LocalSchedules) =
            withContext(Dispatchers.IO) {
                source.changeSources(view(), term, revision, update)
                view()
            }

        suspend fun save(term: AcademicTerm, origin: ScheduleOrigin, revision: Long, edit: ScheduleRuleEdit) =
            withContext(Dispatchers.IO) {
                source.save(view(), term, origin, revision, edit)
                view()
            }
    }
}
