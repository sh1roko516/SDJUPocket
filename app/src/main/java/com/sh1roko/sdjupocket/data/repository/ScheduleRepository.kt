package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.local.CampusDataChanges
import com.sh1roko.sdjupocket.data.local.JwglCacheStore
import com.sh1roko.sdjupocket.data.local.ScheduleRuleEdit
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.local.db.AppDatabase.CourseCacheRow
import com.sh1roko.sdjupocket.data.local.db.SchoolAccountId
import com.sh1roko.sdjupocket.data.local.db.saveRule
import com.sh1roko.sdjupocket.data.local.db.scheduleRules
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.SchedulePayload
import com.sh1roko.sdjupocket.data.model.ScheduleRefresh
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleSource
import com.sh1roko.sdjupocket.data.session.AccountOperation
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.school.ScheduleAdapter
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.school.SchoolVisit
import java.time.Instant
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Owns storage and source selection. Only an explicit school refresh resolves authentication. */
internal class ScheduleRepository(
    private val cacheStore: JwglCacheStore,
    private val sessionStore: SessionStore,
    private val db: AppDatabase,
    private val modules: ModuleStore,
    val visit: SchoolVisit<ScheduleAdapter>,
    private val providers: ScheduleProviders,
) {
    val generation = sessionStore.generation
    val owner = sessionStore.loginName
    private val school = visit.id
    private val calendar = visit.adapter.calendar

    // Only ScheduleSessions retains the active repository. Each visit (including A → B → A)
    // gets its own memory, parsed responses and revision history. Disk ownership is stable.
    private class SchoolRecord(val data: ScheduleLoadResult, val migration: String?)
    private val memory = ScheduleMemory()
    private val responses = ScheduleResponses { raw, term -> visit.adapter.format.decode(term, raw) }
    private val changes = MutableStateFlow(ScheduleRevisions.start())
    val sourceChanges = changes.asStateFlow()
    val ruleChanges = db.ruleChanges(school)

    fun current() = visit.current() && generation == sessionStore.generation &&
        owner.isNotBlank() && owner == sessionStore.loginName

    fun selectedTerm(): AcademicTerm {
        val today = java.time.LocalDate.now(calendar.zone)
        return calendar.restore(today, cacheStore.selectedTerm(school, owner, calendar.current(today).key))
    }

    private fun recordOwner() = db.findAccount(owner)?.let { SchoolAccountId(school, it.id) }

    /** The host checks the captured generation and activation again after constructing this adapter. */
    inner class Source : ScheduleSource {
        override val schoolCalendar get() = calendar
        private val operation = AccountOperation(sessionStore.accounts, modules, Builtin.ScheduleData)
        private val schoolSource by lazy {
            visit.adapter.open(generation) { checkAccess() }
        }

        private fun checkAccess(context: CoroutineContext = EmptyCoroutineContext) {
            operation.check(context)
            if (!current()) throw CancellationException("课表所属学校或账号已切换")
        }

        // Always take locks in account → module → school → database order.
        private fun <T> publish(
            context: CoroutineContext,
            view: ModuleStore.Admission? = null,
            write: () -> T,
        ) = operation.commit(context) {
            // The data admission holds the same module lock for the rest of this commit.
            view?.commit {}
            visit.commit {
                context.ensureActive()
                if (operation.generation != generation || owner != sessionStore.loginName) {
                    throw CancellationException("课表所属账号已切换")
                }
                write()
            }
        }

        fun rememberTerm(view: ModuleStore.Admission, term: AcademicTerm) = publish(EmptyCoroutineContext, view) {
            require(calendar.supports(term))
            cacheStore.selectTerm(school, owner, calendar.current(java.time.LocalDate.now(calendar.zone)).key, term.key)
        }

        // One window may straddle a semester boundary. Include the source revision in both keys.
        private val calendars = ScheduleReads<Pair<AcademicTerm, Long>, LocalSnapshot>(2)
        private val schoolRows = ScheduleReads<Pair<AcademicTerm, Long>, SchoolRecord?>(2)
        private val ruleRows = ScheduleReads<Long, List<ScheduleRule>>(1)

        private fun key(term: AcademicTerm) = term to (changes.value[term]?.version ?: 0L)

        private fun snapshot(term: AcademicTerm): LocalSnapshot {
            require(calendar.supports(term))
            val key = key(term)
            return calendars.get(key) {
                val row = recordOwner()?.let { db.loadCourseCache(it, LocalSchedulesCodec.key(term)) }
                val data = if (row == null) LocalSchedules() else try {
                    LocalSchedulesCodec.decode(term, row.payloadJson, calendar)
                } catch (_: IllegalArgumentException) {
                    throw UnreadableCalendar(row.fetchedAt)
                }
                LocalSnapshot(row?.fetchedAt ?: 0L, data, calendar, providers)
            }
        }

        suspend fun inventory(term: AcademicTerm) = sourceChanges.readTerm(term) {
            checkAccess(currentCoroutineContext())
            val local = snapshot(term)
            // A disabled provider remains explainable without reading its cache or opening its client.
            val index = if (providers.available(ScheduleOrigin.SCHOOL)) offline(term)?.schedule else null
            ScheduleInventory(local.revision, local.data, index, providers, changes.value[term])
        }

        suspend fun changeSources(
            view: ModuleStore.Admission, term: AcademicTerm, expected: Long, edit: SourceEdit,
            validatePreview: () -> Unit = {},
        ) {
            val current = forEdit(term, expected)
            val next = providers.apply(current, edit)
            if (next.overlays.isNotEmpty()) {
                // A new import can change the span just as a change to the ordered selection can.
                val local = LocalSnapshot(expected, next, calendar, providers)
                val combined = local.compose(if (local.includesSchool) offline(term) else null)!!
                combined.composition!!.project(if (combined.hasSchoolData) rules() else emptyList())
            }
            storeSources(view, term, expected, next, validatePreview)
        }

        private suspend fun forEdit(term: AcademicTerm, expected: Long): LocalSchedules {
            checkAccess(currentCoroutineContext())
            val current = snapshot(term)
            require(current.revision == expected) { "课表来源已变更，请重新读取后再操作" }
            return current.data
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
            validatePreview: () -> Unit = {},
        ) {
            val payload = LocalSchedulesCodec.encode(term, data, calendar)
            publish(currentCoroutineContext(), view) {
                validatePreview()
                val account = checkNotNull(resolveOwner())
                db.replaceCalendar(account, LocalSchedulesCodec.key(term), expected, payload)
                invalidate(setOf(term.key), restored = false)
                CampusDataChanges.notifyChanged()
            }
        }

        suspend fun save(
            view: ModuleStore.Admission, term: AcademicTerm, origin: ScheduleOrigin, revision: Long, edit: ScheduleRuleEdit,
        ) {
            require(calendar.supports(term))
            edit.validate(calendar)
            providers.requireProvider(origin)
            if (origin == ScheduleOrigin.SCHOOL) {
                require(origin in forEdit(term, revision).order) { "请重新打开所选课表后编辑" }
                // A restored school document can move the first Monday without a local-source edit.
                // Decode outside the commit gate. A newer publication inside the gate wins.
                val before = changes.value[term]
                val previous = offline(term)
                publish(currentCoroutineContext(), view) {
                    val account = checkNotNull(resolveOwner())
                    synchronized(db) {
                        db.checkCalendarRevision(account, LocalSchedulesCodec.key(term), revision)
                        val latest = memory.peek(owner, term.key) ?: previous.takeIf { changes.value[term] === before }
                        edit.checkCalendar(latest?.schedule?.semester?.firstMonday)
                        db.saveRule(account, edit)
                    }
                }
            } else {
                val data = forEdit(term, revision).withRule(origin, edit, providers)
                storeSources(view, term, revision, data)
            }
        }

        override suspend fun rules(): List<ScheduleRule> = ruleRows.get(ruleChanges.value) {
            recordOwner()?.let(db::scheduleRules).orEmpty().onEach { it.validate(calendar) }
        }

        override suspend fun cachedTermKeys(): List<String> =
            recordOwner()?.let(db::courseCacheTerms).orEmpty()
                .map { it.removePrefix(LocalSchedulesCodec.PREFIX) }.distinct()

        override suspend fun cached(term: AcademicTerm, readOnly: Boolean): ScheduleLoadResult? =
            sourceChanges.readTerm(term) {
                checkAccess(currentCoroutineContext())
                try {
                    val local = snapshot(term)
                    if (!local.includesSchool) local.result
                    else local.compose(if (readOnly) offline(term) else loadSchool(term))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    // A damaged term must not mask the other day at a semester boundary.
                    if (!readOnly) throw error
                    null
                }
            }

        fun refresher(scope: CoroutineScope, committed: (AcademicTerm) -> Unit): ScheduleRefresh {
            // Sleep also consumes the short hand-off window between the overview and week page.
            val requests = ScheduleRefreshes(scope, android.os.SystemClock::elapsedRealtimeNanos)
            return ScheduleRefresh { term ->
                // Capture the entry before reading the selection or joining a request. A source
                // switch (even away and back) and a restore both retire this exact entry.
                val context = currentCoroutineContext()
                val issued = checkNotNull(context[ScheduleRevisions.Issued])
                val entry = publish(context) {
                    if (issued.current(changes.value, term)) memory.entry(owner, term.key) else null
                } ?: return@ScheduleRefresh reloaded(term)
                val local = sourceChanges.readTerm(term) {
                    checkAccess(context)
                    snapshot(term).let { if (it.includesSchool) null else it.result }
                }
                // A manual or ICS index may have taken longer to build than a concurrent restore.
                if (!entry.current) return@ScheduleRefresh reloaded(term)
                local ?: refreshSchool(term, entry, requests, issued.automatic, committed)
            }
        }

        private suspend fun reloaded(term: AcademicTerm) =
            cached(term, readOnly = true) ?: error("课表来源已变更，请重新读取")

        private suspend fun refreshSchool(
            term: AcademicTerm,
            entry: ScheduleMemory.Entry,
            requests: ScheduleRefreshes,
            automatic: Boolean,
            committed: (AcademicTerm) -> Unit,
        ): ScheduleLoadResult {
            val fresh = try {
                requests.load(entry, automatic) {
                    val context = currentCoroutineContext()
                    checkAccess(context)
                    val document = schoolSource.fetch(term)
                    checkAccess(context)
                    val result = ScheduleLoadResult(document.index, System.currentTimeMillis(), fromCache = false)
                    publish(context) {
                        entry.publish(result) {
                            synchronized(db) {
                                context.ensureActive()
                                val target = checkNotNull(resolveOwner())
                                context.ensureActive()
                                check(db.saveCourseCache(target, term.key, document.payload))
                                responses.publish(target.accountId, document)
                            }
                        }?.also { committed(term) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val fallback = cached(term, readOnly = false) ?: throw error
                if (!fallback.includesSchool || !entry.current) return fallback
                return fallback.copy(error = if (fallback.hasSchoolData) ErrorMessages.friendly(error, cached = true)
                    else "教务课表暂不可用，仅显示本地课程")
            }
            if (fresh != null && entry.current) {
                val local = sourceChanges.readTerm(term) { snapshot(term) }
                val combined = local.compose(fresh)
                if (entry.current && combined != null) return combined
            }
            return reloaded(term)
        }

        private fun offline(term: AcademicTerm) = memory.peek(owner, term.key) ?: stored(term)?.data

        private fun stored(term: AcademicTerm): SchoolRecord? = schoolRows.get(key(term)) {
            val id = recordOwner()
            val row = id?.let { db.loadCourseCache(it, term.key) }
            val source = if (row != null) checkNotNull(id) else SchoolAccountId(school, -1L)
            val cached = row ?: run {
                if (school != SchoolId.Sdju) return@get null
                val saved = cacheStore.scheduleSavedAt
                if (cacheStore.scheduleAccount != owner || !term.containsStartOfCache(saved)) return@get null
                CourseCacheRow(source, term.key, saved, cacheStore.scheduleRaw)
            }
            val result = cached.asSchedule(source, term, responses)
                ?: return@get null
            val legacy = cached.payloadJson.takeIf { row == null && SchedulePayload.fits(it) }
            SchoolRecord(result, legacy)
        }

        /** Only the foreground reader may migrate a legacy preference to SQLite. */
        private suspend fun loadSchool(term: AcademicTerm): ScheduleLoadResult? {
            val context = currentCoroutineContext()
            while (true) {
                checkAccess(context)
                val entry = memory.entry(owner, term.key)
                entry.cached()?.let { return it }
                val record = stored(term)
                if (!entry.current) continue
                if (record == null) return entry.cached()
                val published = publish(context) {
                    entry.publish(record.data) {
                        val legacy = record.migration
                        if (legacy != null) synchronized(db) {
                            context.ensureActive()
                            resolveOwner()?.let { target ->
                                context.ensureActive()
                                db.saveCourseCache(target, term.key, legacy, legacyTimestamp = record.data.updatedAt)
                            }
                        }
                    }
                }
                if (published != null) return published
            }
        }
    }

    private fun AcademicTerm.containsStartOfCache(at: Long): Boolean =
        this == calendar.current(Instant.ofEpochMilli(at).atZone(calendar.zone).toLocalDate())

    private fun resolveOwner(): SchoolAccountId? {
        if (owner.isBlank()) return null
        val id = db.findAccount(owner)?.id ?: db.upsertAccount(owner, sessionStore.userName)
        return if (id >= 0L) SchoolAccountId(school, id) else null
    }

    /** Runs under the account commit gate. Never wait for a network refresh inside that gate. */
    internal fun invalidateSchedule(terms: Set<String>) {
        responses.clear()
        invalidate(terms.mapTo(mutableSetOf()) { it.removePrefix(LocalSchedulesCodec.PREFIX) }, restored = true)
    }

    private fun invalidate(keys: Set<String>, restored: Boolean) {
        memory.invalidate(owner, keys) {
            changes.update { it.record(keys, restored) }
        }
    }

}

internal fun CourseCacheRow.asSchedule(
    expected: SchoolAccountId, semester: AcademicTerm, responses: ScheduleResponses,
): ScheduleLoadResult? {
    if (owner != expected || term != semester.key) return null
    return try {
        ScheduleLoadResult(responses.read(owner.accountId, semester, payloadJson), fetchedAt, fromCache = true)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}
