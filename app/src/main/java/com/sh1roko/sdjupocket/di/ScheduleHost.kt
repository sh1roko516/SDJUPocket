package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleRefresh
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleService
import com.sh1roko.sdjupocket.data.model.ScheduleSource
import com.sh1roko.sdjupocket.data.repository.ScheduleRepository
import com.sh1roko.sdjupocket.features.schedule.ScheduleCapabilities
import com.sh1roko.sdjupocket.features.schedule.ScheduleModule
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun scheduleRuntime(source: ScheduleSource, refresh: ScheduleRefresh? = null) =
    assembleModules(buildList {
        add(ScheduleModule())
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
        val runtime = scheduleRuntime(source, ScheduleRefresh(source::refresh))
        val handle = runtime.app.child()
        val lifetime = SupervisorJob(parent)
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
            val service = account.service(ScheduleCapabilities.MODULE_ID, ScheduleCapabilities.reader)
            checkActive()
            service.block()
        } finally {
            checkActive()
        }
    }

    suspend fun loadCached(term: AcademicTerm) = read { loadCached(term) }
    suspend fun refresh(term: AcademicTerm) = read { refresh(term) }
    suspend fun cachedTermKeys() = read { cachedTermKeys() }
    suspend fun localWindow(date: LocalDate, includeTomorrow: Boolean = true) = read { localWindow(date, includeTomorrow) }

    private val retries = MutableStateFlow(0L)
    fun retryRules() = retries.update { it + 1 }

    // A damaged rule must not crash the collector or silently reveal hidden classes. Keep listening.
    val rules = repository.ruleChanges.combine(retries) { _, _ ->
        try {
            read { rules() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }.flowOn(Dispatchers.IO)

    // These mutations are deliberately outside the read capability.
    fun selectedTerm() = if (current()) repository.selectedTerm(owner) else AcademicTerm.current()
    fun rememberTerm(term: AcademicTerm) {
        checkActive()
        source.rememberTerm(term)
    }
    suspend fun save(rule: ScheduleRule, remove: Boolean) {
        checkActive()
        source.save(rule, remove)
    }
}
