package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.local.JwglCacheStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.local.db.AppDatabase.CourseCacheRow
import com.sh1roko.sdjupocket.data.local.db.saveRule
import com.sh1roko.sdjupocket.data.local.db.scheduleRules
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleSource
import com.sh1roko.sdjupocket.data.model.campusTimeZone
import com.sh1roko.sdjupocket.data.remote.jwgl.ScheduleParser
import com.sh1roko.sdjupocket.data.session.AccountOperation
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import java.time.Instant
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Android storage and JWGL adapter. Only an explicit foreground refresh resolves authentication. */
internal class ScheduleRepository(
    private val cacheStore: JwglCacheStore,
    private val sessionStore: SessionStore,
    private val db: AppDatabase,
    private val modules: ModuleStore,
    private val fetch: suspend (Long, AcademicTerm) -> String,
) {
    private val memory = ScheduleMemory()
    val ruleChanges get() = db.ruleChanges

    init {
        sessionStore.onIdentityChanged { memory.clear() }
    }

    fun selectedTerm(owner: String): AcademicTerm {
        val current = AcademicTerm.current()
        return AcademicTerm.restore(current, cacheStore.selectedTerm(owner, current.key))
    }

    /** The host checks the captured generation and activation again after constructing this adapter. */
    inner class Source(private val owner: String) : ScheduleSource {
        private val mutex = Mutex()
        private val operation = AccountOperation(sessionStore.accounts, modules, Builtin.ScheduleData)
        private val generation = operation.generation

        fun rememberTerm(term: AcademicTerm) = operation.commit(EmptyCoroutineContext) {
            cacheStore.selectTerm(owner, AcademicTerm.current().key, term.key)
        }

        suspend fun save(rule: ScheduleRule, remove: Boolean) = withContext(Dispatchers.IO) {
            operation.commit(coroutineContext) {
                val account = checkNotNull(resolveAccountId(owner))
                db.saveRule(account, rule.copy(updatedAt = maxOf(System.currentTimeMillis(), rule.updatedAt + 1)), remove)
            }
        }

        override suspend fun rules(): List<ScheduleRule> =
            db.findAccount(owner)?.let { db.scheduleRules(it.id) }.orEmpty()

        override suspend fun cachedTermKeys(): List<String> =
            db.findAccount(owner)?.let { db.courseCacheTerms(it.id) }.orEmpty()

        override suspend fun cached(term: AcademicTerm, readOnly: Boolean): ScheduleLoadResult? {
            if (!readOnly) return cached(owner, term, operation)
            // A missing/corrupt term must not mask the other day at a semester boundary.
            return try {
                readSnapshot(owner, term, operation, snapshot = null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }

        suspend fun refresh(term: AcademicTerm): ScheduleLoadResult = mutex.withLock {
            val (accountId, entry) = operation.commit(currentCoroutineContext()) {
                resolveAccountId(owner) to memory.entry(owner, term.key)
            }
            try {
                val raw = fetch(generation, term)
                val parsed = ScheduleParser.cachedIndex(accountId ?: -1L, raw, term)
                val result = ScheduleLoadResult(parsed, System.currentTimeMillis(), fromCache = false)
                val published = operation.commit(currentCoroutineContext()) {
                    entry.publish(result) {
                        if (accountId != null) db.saveCourseCache(accountId, term.key, raw)
                    }
                }
                published ?: cached(owner, term, operation) ?: error("恢复后的课表不可用")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                cached(owner, term, operation)?.copy(error = ErrorMessages.friendly(error, cached = true)) ?: throw error
            }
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
        val result = cached.asSchedule(if (row == null) -1L else checkNotNull(id), term) ?: return null
        if (snapshot == null) return result
        return operation.commit(currentCoroutineContext()) {
            snapshot.publish(result) {
                if (row == null) resolveAccountId(account)?.let { target ->
                    db.saveCourseCache(target, term.key, cached.payloadJson, legacyTimestamp = result.updatedAt)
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
        ScheduleParser.clearCachedIndexes()
        memory.invalidate(owner, terms)
    }

}

internal fun CourseCacheRow.asSchedule(ownerId: Long, semester: AcademicTerm): ScheduleLoadResult? {
    if (accountId != ownerId || term != semester.key) return null
    return try {
        ScheduleLoadResult(ScheduleParser.cachedIndex(ownerId, payloadJson, semester), fetchedAt, fromCache = true)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}
