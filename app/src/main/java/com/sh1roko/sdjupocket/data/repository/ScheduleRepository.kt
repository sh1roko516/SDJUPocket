package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.local.JwglCacheStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.local.db.saveRule
import com.sh1roko.sdjupocket.data.local.db.scheduleRules
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleAuthExpiredException
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.remote.jwgl.JwglClient
import com.sh1roko.sdjupocket.data.remote.jwgl.ScheduleParser
import com.sh1roko.sdjupocket.data.session.SessionManager
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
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
class ScheduleRepository(
    private val jwglClient: JwglClient,
    private val cacheStore: JwglCacheStore,
    private val sessionStore: SessionStore,
    private val db: AppDatabase,
    /** 延迟取 SessionManager（与 SessionManager 互相引用，用 lambda 打断循环依赖） */
    private val sessionProvider: () -> SessionManager,
) {

    /** Each view model binds to the current login, even if a delayed write outlives the page. */
    inner class RuleSession internal constructor() {
        private val owner = sessionStore.loginName
        private val generation = sessionStore.generation
        private fun active() = owner.isNotBlank() && owner == sessionStore.loginName && generation == sessionStore.generation

        val rules = db.ruleChanges.map {
            val id = if (active()) db.findAccount(owner)?.id else null
            val rows = id?.let { db.scheduleRules(it) }.orEmpty()
            if (active()) rows else emptyList()
        }.flowOn(Dispatchers.IO)

        suspend fun save(rule: ScheduleRule, remove: Boolean = false) = withContext(Dispatchers.IO) {
            check(active())
            val account = checkNotNull(resolveAccountId(owner))
            check(active())
            db.saveRule(account, rule.copy(updatedAt = maxOf(System.currentTimeMillis(), rule.updatedAt + 1)), remove)
        }
    }

    private val mutex = Mutex()
    private val tokenLock = Any()
    private var tokenGeneration = 0L

    private val memory = ConcurrentHashMap<Pair<String, AcademicTerm>, ScheduleLoadResult>()

    fun selectedTerm(): AcademicTerm {
        val current = AcademicTerm.current()
        return AcademicTerm.restore(current, cacheStore.selectedTerm(sessionStore.loginName, current.key))
    }

    fun rememberTerm(term: AcademicTerm) {
        cacheStore.selectTerm(sessionStore.loginName, AcademicTerm.current().key, term.key)
    }

    suspend fun cachedTermKeys(): List<String> = withContext(Dispatchers.IO) {
        val owner = sessionStore.loginName
        val generation = sessionStore.generation
        val keys = db.findAccount(owner)?.let { db.courseCacheTerms(it.id) }.orEmpty()
        if (generation == sessionStore.generation && owner == sessionStore.loginName) keys else emptyList()
    }

    fun hasValidToken(): Boolean =
        cacheStore.idToken.isNotEmpty() && cacheStore.idTokenExpiresAt > System.currentTimeMillis()

    fun tokenExpiresAt(): Long = cacheStore.idTokenExpiresAt

    /** 用学号密码换 idToken 并缓存 */
    suspend fun refreshToken(username: String, password: String) {
        val requestGeneration = synchronized(tokenLock) { tokenGeneration }
        withContext(Dispatchers.IO) {
            val token = jwglClient.fetchIdToken(username, password)
            synchronized(tokenLock) {
                if (tokenGeneration != requestGeneration || sessionStore.username != username) {
                    throw CancellationException("会话已失效")
                }
                cacheStore.saveToken(token, jwglClient.expiresAtMillis(token))
            }
        }
    }

    /** 登录时预热 idToken；失败不阻塞登录（课表页会用缓存兜底） */
    suspend fun warmUpToken(username: String, password: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching { refreshToken(username, password) }
        }

    /** Never make a cached term wait behind a different semester's network request. */
    suspend fun loadCached(term: AcademicTerm = AcademicTerm.current()): ScheduleLoadResult? =
        withContext(Dispatchers.IO) { cached(sessionStore.loginName, term) }

    suspend fun refresh(term: AcademicTerm = AcademicTerm.current()): ScheduleLoadResult = withContext(Dispatchers.IO) {
        val account = sessionStore.loginName
        val generation = sessionStore.generation
        fun checkOwner() {
            if (account.isBlank() || account != sessionStore.loginName || generation != sessionStore.generation) {
                throw CancellationException("校园账号已切换")
            }
        }
        mutex.withLock {
            checkOwner()
            val accountId = resolveAccountId(account)
            try {
                val raw = sessionProvider().run(SessionManager.Scope.JWGL) {
                    checkOwner()
                    if (!hasValidToken()) throw ScheduleAuthExpiredException("教务登录态无效")
                    jwglClient.fetchSchedulesRaw(cacheStore.idToken, term.queryMonth)
                }
                val parsed = ScheduleParser.parse(raw, term)
                currentCoroutineContext().ensureActive()
                checkOwner()
                val result = ScheduleLoadResult(parsed, System.currentTimeMillis(), fromCache = false)
                if (accountId != null) db.saveCourseCache(accountId, term.key, raw)
                memory[account to term] = result
                result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                checkOwner()
                cached(account, term)?.copy(error = ErrorMessages.friendly(error)) ?: throw error
            }
        }
    }

    private fun cached(account: String, term: AcademicTerm): ScheduleLoadResult? {
        if (account.isBlank()) return null
        val key = account to term
        memory[key]?.let { return it.copy(fromCache = true) }
        val accountId = resolveAccountId(account) ?: return null
        val row = db.loadCourseCache(accountId, term.key)
        // Pre-SQLite caches must not masquerade as another semester.
        if (row == null && (cacheStore.scheduleAccount != account ||
                !term.containsStartOfCache(cacheStore.scheduleSavedAt))) return null
        val raw = row?.payloadJson ?: cacheStore.scheduleRaw
        val parsed = runCatching { ScheduleParser.parse(raw, term) }.getOrNull() ?: return null
        val result = ScheduleLoadResult(parsed, row?.fetchedAt ?: cacheStore.scheduleSavedAt, fromCache = true)
        if (row == null) db.saveCourseCache(accountId, term.key, raw, legacyTimestamp = result.updatedAt)
        return memory.putIfAbsent(key, result)?.copy(fromCache = true) ?: result
    }

    private fun AcademicTerm.containsStartOfCache(at: Long): Boolean =
        this == AcademicTerm.current(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate())

    private fun resolveAccountId(account: String): Long? {
        if (account.isBlank()) return null
        val id = db.upsertAccount(account, sessionStore.userName)
        return if (id >= 0L) id else null
    }

    /** 退出登录：只清 token/内存，**保留**课表本地缓存（task-11） */
    fun clearTokenState() {
        synchronized(tokenLock) {
            tokenGeneration++
            memory.clear()
            cacheStore.clearToken()
        }
    }

    suspend fun invalidateSchedule() = mutex.withLock {
        memory.clear()
    }

    fun clear() {
        synchronized(tokenLock) {
            tokenGeneration++
            memory.clear()
            cacheStore.clear()
        }
    }
}
