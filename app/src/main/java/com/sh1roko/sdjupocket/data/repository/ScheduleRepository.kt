package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.session.AccountOperation
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.data.local.JwglCacheStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.local.db.saveRule
import com.sh1roko.sdjupocket.data.local.db.scheduleRules
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.session.JwglSession
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.remote.jwgl.JwglClient
import com.sh1roko.sdjupocket.data.remote.jwgl.ScheduleParser
import com.sh1roko.sdjupocket.data.session.SessionManager
import java.time.Instant
import com.sh1roko.sdjupocket.data.model.campusTimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 课表仓库（M7 离线可用）：
 * - 原始 JSON 落 SQLite（accountId+term 唯一，**不设 TTL**），登出不清除；
 * - 读取顺序：内存 -> SQLite（无论多旧先给）-> 网络；
 * - 网络失败但有缓存时返回缓存（fromCache=true + error 原因），页面展示「离线数据 · 更新于 xx」；
 * - 会话过期由 SessionManager 静默续期（task-10），续期成功后再刷新。
 */
class ScheduleRepository internal constructor(
    private val jwglClient: JwglClient,
    private val cacheStore: JwglCacheStore,
    private val sessionStore: SessionStore,
    private val db: AppDatabase,
    private val jwgl: JwglSession,
    private val session: SessionManager,
    private val modules: ModuleStore,
) {

    /** Each view model binds to the current login, even if a delayed write outlives the page. */
    inner class RuleSession internal constructor() {
        private val owner = sessionStore.loginName
        private val operation = AccountOperation(sessionStore.accounts, modules, Builtin.ScheduleData)
        private val generation = operation.generation
        private fun active() = owner.isNotBlank() && owner == sessionStore.loginName && generation == sessionStore.generation

        val rules = db.ruleChanges.map {
            val id = if (active()) db.findAccount(owner)?.id else null
            val rows = id?.let { db.scheduleRules(it) }.orEmpty()
            if (active()) rows else emptyList()
        }.flowOn(Dispatchers.IO)

        suspend fun save(rule: ScheduleRule, remove: Boolean = false) = withContext(Dispatchers.IO) {
            operation.commit(coroutineContext) {
                check(active())
                val account = checkNotNull(resolveAccountId(owner))
                db.saveRule(account, rule.copy(updatedAt = maxOf(System.currentTimeMillis(), rule.updatedAt + 1)), remove)
            }
        }
    }

    private val mutex = Mutex()
    private val memory = ScheduleMemory()

    init {
        sessionStore.onIdentityChanged { memory.clear() }
    }

    fun selectedTerm(): AcademicTerm {
        val current = AcademicTerm.current()
        return AcademicTerm.restore(current, cacheStore.selectedTerm(sessionStore.loginName, current.key))
    }

    fun rememberTerm(term: AcademicTerm) {
        cacheStore.selectTerm(sessionStore.loginName, AcademicTerm.current().key, term.key)
    }

    /** A queued read belongs to the account and module activation that requested it. */
    private suspend fun <T> withSchedule(block: suspend CoroutineScope.(String, AccountOperation) -> T): T {
        val operation = AccountOperation(sessionStore.accounts, modules, Builtin.ScheduleData)
        val owner = sessionStore.loginName
        return withContext(Dispatchers.IO) {
            operation.check(coroutineContext)
            block(owner, operation).also { operation.check(coroutineContext) }
        }
    }

    suspend fun cachedTermKeys(): List<String> = withSchedule { owner, _ ->
        db.findAccount(owner)?.let { db.courseCacheTerms(it.id) }.orEmpty()
    }

    /** Never make a cached term wait behind a different semester's network request. */
    suspend fun loadCached(term: AcademicTerm = AcademicTerm.current()): ScheduleLoadResult? =
        withSchedule { owner, operation -> cached(owner, term, operation) }

    suspend fun refresh(term: AcademicTerm = AcademicTerm.current()): ScheduleLoadResult = withSchedule { account, operation ->
        val generation = operation.generation
        fun checkOwner() {
            if (account.isBlank() || account != sessionStore.loginName || generation != sessionStore.generation) {
                throw CancellationException("校园账号已切换")
            }
        }
        mutex.withLock {
            checkOwner()
            val (accountId, entry) = operation.commit(coroutineContext) {
                resolveAccountId(account) to memory.entry(account, term.key)
            }
            try {
                val raw = session.run(SessionManager.Scope.JWGL, generation) {
                    jwglClient.fetchSchedulesRaw(jwgl.token(generation), term.queryMonth)
                }
                val parsed = ScheduleParser.cachedIndex(accountId ?: -1L, raw, term)
                currentCoroutineContext().ensureActive()
                checkOwner()
                val result = ScheduleLoadResult(parsed, System.currentTimeMillis(), fromCache = false)
                val published = operation.commit(coroutineContext) {
                    entry.publish(result) {
                        if (accountId != null) db.saveCourseCache(accountId, term.key, raw)
                    }
                }
                published ?: cached(account, term, operation) ?: error("恢复后的课表不可用")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                checkOwner()
                cached(account, term, operation)?.copy(error = ErrorMessages.friendly(error, cached = true)) ?: throw error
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
        snapshot: ScheduleMemory.Entry,
    ): ScheduleLoadResult? {
        snapshot.cached()?.let { return it }
        val row = db.findAccount(account)?.let { db.loadCourseCache(it.id, term.key) }
        // Pre-SQLite caches must not masquerade as another semester.
        if (row == null && (cacheStore.scheduleAccount != account ||
                !term.containsStartOfCache(cacheStore.scheduleSavedAt))) return null
        val raw = row?.payloadJson ?: cacheStore.scheduleRaw
        val parsed = runCatching { ScheduleParser.cachedIndex(row?.accountId ?: -1L, raw, term) }.getOrNull() ?: return null
        val result = ScheduleLoadResult(parsed, row?.fetchedAt ?: cacheStore.scheduleSavedAt, fromCache = true)
        return operation.commit(currentCoroutineContext()) {
            snapshot.publish(result) {
                if (row == null) resolveAccountId(account)?.let { id ->
                    db.saveCourseCache(id, term.key, raw, legacyTimestamp = result.updatedAt)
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
