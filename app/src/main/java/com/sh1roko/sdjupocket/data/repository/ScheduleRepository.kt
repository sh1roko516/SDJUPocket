package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.local.JwglCacheStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.model.ScheduleAuthExpiredException
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.remote.jwgl.JwglClient
import com.sh1roko.sdjupocket.data.remote.jwgl.ScheduleParser
import com.sh1roko.sdjupocket.data.session.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 课表仓库：
 * - idToken 缓存（exp 从 JWT 里解，约 8.3h）；登录时预热，过期抛 [ScheduleAuthExpiredException]
 * - 课表原始 JSON 按账号缓存 6h（SharedPreferences），内存再缓存解析结果
 */
class ScheduleRepository(
    private val jwglClient: JwglClient,
    private val cacheStore: JwglCacheStore,
    private val sessionStore: SessionStore,
    /** 延迟取 SessionManager（与 SessionManager 互相引用，用 lambda 打断循环依赖） */
    private val sessionProvider: () -> SessionManager,
) {

    private val mutex = Mutex()

    @Volatile
    private var memorySchedule: List<ScheduleEntry>? = null

    @Volatile
    private var memoryAccount: String = ""

    fun hasValidToken(): Boolean =
        cacheStore.idToken.isNotEmpty() && cacheStore.idTokenExpiresAt > System.currentTimeMillis()

    fun tokenExpiresAt(): Long = cacheStore.idTokenExpiresAt

    /** 用学号密码换 idToken 并缓存 */
    suspend fun refreshToken(username: String, password: String) = withContext(Dispatchers.IO) {
        val token = jwglClient.fetchIdToken(username, password)
        cacheStore.saveToken(token, jwglClient.expiresAtMillis(token))
    }

    /** 登录时预热 idToken；失败不阻塞登录（课表页会提示重试） */
    suspend fun warmUpToken(username: String, password: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching { refreshToken(username, password) }
        }

    /** 加载课表（优先内存 -> 本地缓存 -> 网络） */
    suspend fun loadSchedule(forceRefresh: Boolean = false): List<ScheduleEntry> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val account = sessionStore.loginName
                if (!forceRefresh) {
                    val memory = memorySchedule
                    if (memory != null && memoryAccount == account) return@withLock memory

                    val cachedRaw = cacheStore.scheduleRaw
                    val cacheFresh = System.currentTimeMillis() - cacheStore.scheduleSavedAt < CACHE_TTL_MILLIS
                    if (cachedRaw.isNotEmpty() && cacheStore.scheduleAccount == account && cacheFresh) {
                        val parsed = ScheduleParser.parse(cachedRaw)
                        memorySchedule = parsed
                        memoryAccount = account
                        return@withLock parsed
                    }
                }
                // 教务 idToken 过期 -> SessionManager 用保存的凭据静默重登后重试
                val raw = sessionProvider().run(SessionManager.Scope.JWGL) {
                    if (!hasValidToken()) {
                        throw ScheduleAuthExpiredException("教务登录态无效")
                    }
                    jwglClient.fetchSchedulesRaw(cacheStore.idToken)
                }
                cacheStore.saveSchedule(account, raw)
                val parsed = ScheduleParser.parse(raw)
                memorySchedule = parsed
                memoryAccount = account
                parsed
            }
        }

    /** 退出登录时只清 token/内存，保留课表本地缓存（task-11：登出不清课表） */
    fun clearTokenState() {
        memorySchedule = null
        memoryAccount = ""
        cacheStore.clearToken()
    }

    fun clear() {
        memorySchedule = null
        memoryAccount = ""
        cacheStore.clear()
    }

    private companion object {
        const val CACHE_TTL_MILLIS = 6L * 60L * 60L * 1000L
    }
}
