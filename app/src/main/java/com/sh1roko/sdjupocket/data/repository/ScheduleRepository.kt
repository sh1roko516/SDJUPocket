package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.SchedulePayload
import com.sh1roko.sdjupocket.data.local.ScheduleRuleEdit
import com.sh1roko.sdjupocket.data.local.CampusDataChanges
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.local.JwglCacheStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.local.db.AppDatabase.CourseCacheRow
import com.sh1roko.sdjupocket.data.local.db.saveRule
import com.sh1roko.sdjupocket.data.local.db.scheduleRules
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import com.sh1roko.sdjupocket.data.model.ScheduleRefresh
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleSource
import com.sh1roko.sdjupocket.data.model.campusTimeZone
import com.sh1roko.sdjupocket.data.model.SchoolScheduleFormat
import com.sh1roko.sdjupocket.data.model.SchoolScheduleSource
import com.sh1roko.sdjupocket.data.session.AccountOperation
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import java.time.Instant
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive

/** Owns storage and source selection. Only an explicit school refresh resolves authentication. */
internal class ScheduleRepository(
    private val cacheStore: JwglCacheStore,
    private val sessionStore: SessionStore,
    private val db: AppDatabase,
    private val modules: ModuleStore,
    format: SchoolScheduleFormat,
    private val openSchool: (Long) -> SchoolScheduleSource,
) {
    private val memory = ScheduleMemory()
    private val responses = ScheduleResponses { raw, term -> format.decode(term, raw) }
    private val changes = MutableStateFlow(ScheduleRevisions.Empty)
    val sourceChanges = changes.asStateFlow()
    val ruleChanges get() = db.ruleChanges

    init {
        sessionStore.onIdentityChanged {
            memory.clear()
            responses.clear()
            changes.value = ScheduleRevisions.Empty
        }
    }

    fun selectedTerm(owner: String): AcademicTerm {
        val today = java.time.LocalDate.now(campusTimeZone)
        return AcademicTerm.restore(today, cacheStore.selectedTerm(owner, AcademicTerm.current(today).key))
    }

    /** The host checks the captured generation and activation again after constructing this adapter. */
    inner class Source(private val owner: String) : ScheduleSource {
        private val operation = AccountOperation(sessionStore.accounts, modules, Builtin.ScheduleData)
        private val schoolSource by lazy { openSchool(operation.generation) }

        fun rememberTerm(view: ModuleStore.Admission, term: AcademicTerm) = operation.commit(EmptyCoroutineContext) {
            view.commit { cacheStore.selectTerm(owner, AcademicTerm.current().key, term.key) }
        }

        // One immutable, account-scoped snapshot. Backup and local edits both advance changes.
        @Volatile private var recent: LocalSnapshot? = null

        private fun snapshot(term: AcademicTerm): LocalSnapshot {
            val version = changes.value[term]?.version ?: 0L
            recent?.takeIf { it.term == term && it.version == version }?.let { return it }
            val row = db.findAccount(owner)?.let { db.loadCourseCache(it.id, LocalSchedulesCodec.key(term)) }
            val data = if (row == null) LocalSchedules() else try {
                LocalSchedulesCodec.decode(term, row.payloadJson)
            } catch (_: IllegalArgumentException) {
                throw UnreadableCalendar(row.fetchedAt)
            }
            return LocalSnapshot(term, version, row?.fetchedAt ?: 0L, data).also { recent = it }
        }

        suspend fun inventory(term: AcademicTerm): ScheduleInventory {
            val local = snapshot(term)
            val school = readSnapshot(owner, term, operation, snapshot = null)?.schedule
            return ScheduleInventory(local.revision, local.data, school)
        }

        suspend fun changeSources(
            view: ModuleStore.Admission, term: AcademicTerm, expected: Long, update: (LocalSchedules) -> LocalSchedules,
        ) {
            val current = snapshot(term)
            require(current.revision == expected) { "课表来源已变更，请重新读取后再操作" }
            storeSources(view, term, expected, update(current.data))
        }

        suspend fun resetUnreadable(view: ModuleStore.Admission, term: AcademicTerm, expected: Long) {
            try {
                snapshot(term)
                error("课表可用，不能重置")
            } catch (error: UnreadableCalendar) {
                require(error.revision == expected) { "课表来源已变更，请重新读取后再操作" }
            }
            storeSources(view, term, expected, LocalSchedules())
        }

        private suspend fun storeSources(
            view: ModuleStore.Admission, term: AcademicTerm, expected: Long, data: LocalSchedules,
        ) {
            val payload = LocalSchedulesCodec.encode(term, data)
            operation.commit(currentCoroutineContext()) {
                view.commit {
                    val account = checkNotNull(resolveAccountId(owner))
                    db.replaceCalendar(account, LocalSchedulesCodec.key(term), expected, payload)
                    invalidate(owner, setOf(term.key), restored = false)
                    CampusDataChanges.notifyChanged()
                }
            }
        }

        suspend fun save(
            view: ModuleStore.Admission, term: AcademicTerm, origin: ScheduleOrigin, revision: Long, edit: ScheduleRuleEdit,
        ) {
            if (origin == ScheduleOrigin.SCHOOL) {
                operation.commit(currentCoroutineContext()) {
                    view.commit {
                        val account = checkNotNull(resolveAccountId(owner))
                        synchronized(db) {
                            db.checkCalendarRevision(account, LocalSchedulesCodec.key(term), revision)
                            db.saveRule(account, edit)
                        }
                    }
                }
            } else {
                changeSources(view, term, revision) { it.withRule(origin, edit) }
            }
        }

        override suspend fun rules(): List<ScheduleRule> =
            db.findAccount(owner)?.let { db.scheduleRules(it.id) }.orEmpty()

        override suspend fun cachedTermKeys(): List<String> =
            db.findAccount(owner)?.let { db.courseCacheTerms(it.id) }.orEmpty()
                .map { it.removePrefix(LocalSchedulesCodec.PREFIX) }.distinct()

        override suspend fun cached(term: AcademicTerm, readOnly: Boolean): ScheduleLoadResult? {
            if (!readOnly) {
                while (true) {
                    operation.check(currentCoroutineContext())
                    val local = snapshot(term)
                    val selected = local.result ?: cached(owner, term, operation)?.copy(sourceRevision = local.revision)
                    if (local.version == (changes.value[term]?.version ?: 0L)) return selected
                }
            }
            // A missing/corrupt term must not mask the other day at a semester boundary.
            return try {
                snapshot(term).result ?: readSnapshot(owner, term, operation, snapshot = null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }

        fun refresher(scope: CoroutineScope, committed: (AcademicTerm) -> Unit): ScheduleRefresh {
            val requests = ScheduleRefreshes(scope)
            return ScheduleRefresh { term ->
                // Capture the entry before reading the selection or joining a request. A source
                // switch (even away and back) and a restore both retire this exact entry.
                val context = currentCoroutineContext()
                val issued = checkNotNull(context[ScheduleRevisions.Issued])
                val entry = operation.commit(context) {
                    if (issued.current(changes.value, term)) memory.entry(owner, term.key) else null
                } ?: return@ScheduleRefresh cached(term, readOnly = true) ?: error("课表来源已变更，请重新读取")
                snapshot(term).result ?: refreshSchool(term, entry, requests, committed)
            }
        }

        private suspend fun refreshSchool(
            term: AcademicTerm,
            entry: ScheduleMemory.Entry,
            requests: ScheduleRefreshes,
            committed: (AcademicTerm) -> Unit,
        ): ScheduleLoadResult {
            val fresh = try {
                requests.load(entry) {
                    val context = currentCoroutineContext()
                    operation.check(context)
                    val document = schoolSource.fetch(term)
                    require(document.term == term)
                    val result = ScheduleLoadResult(document.index, System.currentTimeMillis(), fromCache = false)
                    operation.commit(context) {
                        entry.publish(result) {
                            synchronized(db) {
                                context.ensureActive()
                                val accountId = checkNotNull(resolveAccountId(owner))
                                context.ensureActive()
                                check(db.saveCourseCache(accountId, term.key, document.payload))
                                responses.publish(accountId, document)
                            }
                        }?.also { committed(term) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val fallback = cached(term, readOnly = false) ?: throw error
                if (fallback.origin != ScheduleOrigin.SCHOOL || !entry.current) return fallback
                return fallback.copy(error = ErrorMessages.friendly(error, cached = true))
            }
            val local = snapshot(term)
            if (fresh != null && entry.current) return fresh.copy(sourceRevision = local.revision)
            return cached(term, readOnly = false) ?: error("课表来源已变更，请重新读取")
        }
    }

    private suspend fun cached(account: String, term: AcademicTerm, operation: AccountOperation): ScheduleLoadResult? {
        if (account.isBlank()) return null
        while (true) {
            operation.check(currentCoroutineContext())
            val snapshot = memory.entry(account, term.key)
            val value = readSnapshot(account, term, operation, snapshot)
            if (snapshot.current) return value
        }
    }

    private suspend fun readSnapshot(
        account: String,
        term: AcademicTerm,
        operation: AccountOperation,
        snapshot: ScheduleMemory.Entry?,
    ): ScheduleLoadResult? {
        snapshot?.cached()?.let { return it }
        val id = db.findAccount(account)?.id
        val row = id?.let { db.loadCourseCache(it, term.key) }
        val cached = row ?: run {
            // Pre-SQLite caches must not masquerade as another semester.
            val saved = cacheStore.scheduleSavedAt
            if (cacheStore.scheduleAccount != account || !term.containsStartOfCache(saved)) return null
            CourseCacheRow(-1L, term.key, saved, cacheStore.scheduleRaw)
        }
        val result = cached.asSchedule(if (row == null) -1L else checkNotNull(id), term, responses) ?: return null
        if (snapshot == null) return result
        // Do not move an unexportable legacy row into SQLite. Its original remains readable.
        val migrate = row == null && SchedulePayload.fits(cached.payloadJson)
        val context = currentCoroutineContext()
        return operation.commit(context) {
            snapshot.publish(result) {
                if (migrate) synchronized(db) {
                    context.ensureActive()
                    resolveAccountId(account)?.let { target ->
                        context.ensureActive()
                        db.saveCourseCache(target, term.key, cached.payloadJson, legacyTimestamp = result.updatedAt)
                    }
                }
            }
        }
    }

    private fun AcademicTerm.containsStartOfCache(at: Long): Boolean =
        this == AcademicTerm.current(Instant.ofEpochMilli(at).atZone(campusTimeZone).toLocalDate())

    private fun resolveAccountId(account: String): Long? {
        if (account.isBlank()) return null
        val id = db.upsertAccount(account, sessionStore.userName)
        return if (id >= 0L) id else null
    }

    /** Runs under the account commit gate. Never wait for a network refresh inside that gate. */
    internal fun invalidateSchedule(owner: String, terms: Set<String>) {
        responses.clear()
        invalidate(owner, terms.mapTo(mutableSetOf()) { it.removePrefix(LocalSchedulesCodec.PREFIX) }, restored = true)
    }

    private fun invalidate(owner: String, keys: Set<String>, restored: Boolean) {
        memory.invalidate(owner, keys) {
            changes.update { it.record(keys, restored) }
        }
    }

}

internal fun CourseCacheRow.asSchedule(
    ownerId: Long, semester: AcademicTerm, responses: ScheduleResponses,
): ScheduleLoadResult? {
    if (accountId != ownerId || term != semester.key) return null
    return try {
        ScheduleLoadResult(responses.read(ownerId, semester, payloadJson), fetchedAt, fromCache = true)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}
