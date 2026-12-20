package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.local.JwglCacheStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.local.db.saveRule
import com.sh1roko.sdjupocket.data.local.db.scheduleRules
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleRules
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import com.sh1roko.sdjupocket.data.model.ScheduleAuthExpiredException
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import com.sh1roko.sdjupocket.data.remote.jwgl.JwglClient
import com.sh1roko.sdjupocket.data.remote.jwgl.ScheduleParser
import com.sh1roko.sdjupocket.data.session.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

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
            if (active()) ScheduleRules(rows) else ScheduleRules.Empty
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

    @Volatile
    private var memorySchedule: ScheduleIndex? = null

    @Volatile
    private var memoryAccount: String = ""

    @Volatile
    private var memoryUpdatedAt: Long = 0L

    @Volatile
    private var legacyCacheMigrated: Boolean = false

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

    /** 只读缓存（内存 -> SQLite），不发网络；没有缓存返回 null */
    suspend fun loadCached(): ScheduleLoadResult? = withContext(Dispatchers.IO) {
        mutex.withLock { cachedLocked() }
    }

    /** 强制拉网络；失败时回退到缓存（fromCache=true，error 记录原因） */
    suspend fun refresh(): ScheduleLoadResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val account = sessionStore.loginName
            val accountId = resolveAccountId(account)
            try {
                val raw = sessionProvider().run(SessionManager.Scope.JWGL) {
                    if (!hasValidToken()) {
                        throw ScheduleAuthExpiredException("教务登录态无效")
                    }
                    jwglClient.fetchSchedulesRaw(cacheStore.idToken)
                }
                val parsed = ScheduleParser.parse(raw)
                val now = System.currentTimeMillis()
                memorySchedule = parsed
                memoryAccount = account
                memoryUpdatedAt = now
                if (accountId != null) {
                    db.saveCourseCache(accountId, termKey(now), raw)
                    legacyCacheMigrated = true
                }
                ScheduleLoadResult(parsed, now, fromCache = false)
            } catch (error: Throwable) {
                val cached = cachedLocked()
                if (cached != null) {
                    cached.copy(
                        fromCache = true,
                        error = ErrorMessages.friendly(error),
                    )
                } else {
                    throw error
                }
            }
        }
    }

    /**
     * 兼容旧调用点：forceRefresh=false 时优先返回缓存（页面秒开），true 时强制刷新。
     */
    suspend fun loadSchedule(forceRefresh: Boolean = false): ScheduleLoadResult = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            loadCached()?.let { return@withContext it }
        }
        refresh()
    }

    private suspend fun cachedLocked(): ScheduleLoadResult? {
        val account = sessionStore.loginName
        if (account.isBlank()) return null
        memorySchedule?.let { schedule ->
            if (memoryAccount == account) {
                return ScheduleLoadResult(schedule, memoryUpdatedAt, fromCache = true)
            }
        }
        val accountId = resolveAccountId(account) ?: return null
        migrateLegacyCacheIfNeeded(accountId, account)
        val row = db.loadCourseCache(accountId) ?: return null
        val parsed = runCatching { ScheduleParser.parse(row.payloadJson) }.getOrNull() ?: return null
        memorySchedule = parsed
        memoryAccount = account
        memoryUpdatedAt = row.fetchedAt
        return ScheduleLoadResult(parsed, row.fetchedAt, fromCache = true)
    }

    /** 老版本把课表缓存在 SharedPreferences（6h TTL），升级后一次性导入 SQLite */
    private fun migrateLegacyCacheIfNeeded(accountId: Long, account: String) {
        if (legacyCacheMigrated) return
        legacyCacheMigrated = true
        if (db.loadCourseCache(accountId) != null) return
        val raw = cacheStore.scheduleRaw
        if (raw.isBlank()) return
        if (cacheStore.scheduleAccount.isNotEmpty() && cacheStore.scheduleAccount != account) return
        val savedAt = cacheStore.scheduleSavedAt.takeIf { it > 0L } ?: System.currentTimeMillis()
        db.saveCourseCache(accountId, termKey(savedAt), raw)
    }

    private fun resolveAccountId(account: String): Long? {
        if (account.isBlank()) return null
        val id = db.upsertAccount(account, sessionStore.userName)
        return if (id >= 0L) id else null
    }

    /** 学期标识只用于唯一键/可读性，不参与业务逻辑 */
    private fun termKey(at: Long = System.currentTimeMillis()): String {
        val date = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
        val startYear = if (date.monthValue >= 9) date.year else date.year - 1
        val term = if (date.monthValue >= 9 || date.monthValue <= 1) 1 else 2
        return startYear.toString() + "-" + (startYear + 1) + "-" + term
    }

    /** 退出登录：只清 token/内存，**保留**课表本地缓存（task-11） */
    fun clearTokenState() {
        synchronized(tokenLock) {
            tokenGeneration++
            memorySchedule = null
            memoryAccount = ""
            memoryUpdatedAt = 0L
            cacheStore.clearToken()
        }
    }

    suspend fun invalidateSchedule() = mutex.withLock {
        memorySchedule = null
        memoryAccount = ""
        memoryUpdatedAt = 0L
    }

    fun clear() {
        synchronized(tokenLock) {
            tokenGeneration++
            memorySchedule = null
            memoryAccount = ""
            memoryUpdatedAt = 0L
            cacheStore.clear()
        }
    }
}
