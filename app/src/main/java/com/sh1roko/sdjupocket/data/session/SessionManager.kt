package com.sh1roko.sdjupocket.data.session

import android.util.Log
import com.sh1roko.sdjupocket.BuildConfig
import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.model.AuthExpiredException
import com.sh1roko.sdjupocket.data.model.CasException
import com.sh1roko.sdjupocket.data.model.DataSourceUnavailableException
import com.sh1roko.sdjupocket.data.model.EpayException
import com.sh1roko.sdjupocket.data.model.MportalException
import com.sh1roko.sdjupocket.data.model.ScheduleAuthExpiredException
import com.sh1roko.sdjupocket.data.repository.ErrorMessages
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import com.sh1roko.sdjupocket.data.remote.mportal.MportalClient
import com.sh1roko.sdjupocket.data.remote.mportal.PersistentCookieJar
import com.sh1roko.sdjupocket.data.remote.station.StationProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 统一会话管理（M7）：请求前检查 + 过期静默续期 + 并发去重。
 *
 * 三个会话相互关联但过期时间不同：
 * - [Scope.MPORTAL]：融合门户 SESSION（达达码）
 * - [Scope.JWGL]：教务 idToken（课表，TTL 约 8.3h）
 * - [Scope.EPAY]：aTrust sid + epay 会话（校园卡/电费，约 30 分钟）
 *
 * 续期策略：用 [CredentialStore] 里 Keystore 加密保存的账号密码跑一次 CAS 登录，
 * 同时重建 mportal 会话、教务 idToken、aTrust+epay 会话；并发请求用 [loginMutex] 去重，
 * 只有密码真的失效或需要图形验证码时才抛 [AuthExpiredException] 让 UI 提示手动登录。
 */
class SessionManager(
    private val credentials: CredentialStore,
    private val casClient: CasClient,
    private val mportalClient: MportalClient,
    private val sessionStore: SessionStore,
    private val cookieJar: PersistentCookieJar,
    private val scheduleTokenValid: () -> Boolean,
    private val epayReady: () -> Boolean,
    private val scheduleTokenRefresh: suspend (String, String) -> Unit,
    private val epayWarmUp: suspend (String, String) -> Unit,
) {

    enum class Scope { MPORTAL, JWGL, EPAY }

    private val loginMutex = Mutex()
    private val stateLock = Any()
    private var generation = 0L

    @Volatile
    private var lastReloginAt = 0L

    /** 只有密码错误/验证码才置 true，UI 可据此提示「请重新登录」 */
    @Volatile
    var manualLoginRequired: Boolean = false
        private set

    fun isValid(scope: Scope): Boolean = when (scope) {
        Scope.MPORTAL -> sessionStore.isLoggedIn
        Scope.JWGL -> scheduleTokenValid()
        Scope.EPAY -> epayReady()
    }

    fun hasSavedCredentials(): Boolean = credentials.has()

    /**
     * 在指定会话作用域内执行请求：
     * 1) 会话无效先静默续期；
     * 2) 请求过程中因会话过期失败，再续期并重试 **一次**。
     */
    suspend fun <T> run(scope: Scope, block: suspend () -> T): T {
        if (!isValid(scope)) silentRelogin(scope)
        return try {
            block()
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            DebugTrace.log("run caught scope=" + scope + " err=" + error.javaClass.simpleName)
            if (!isAuthFailure(error)) throw error
            silentRelogin(scope)
            block()
        }
    }

    /** 只保证会话可用（不包裹请求），供数据源/仓库调用 */
    suspend fun ensure(scope: Scope) {
        if (!isValid(scope)) silentRelogin(scope)
    }

    /** CAS 登录失败等无法自动续期的异常（含网络层失败时抛出，UI 展示为普通错误） */
    suspend fun silentRelogin(scope: Scope) {
        val cookieGeneration = cookieJar.currentGeneration()
        withContext(Dispatchers.IO + cookieJar.requestContext(cookieGeneration)) {
            val requestGeneration = synchronized(stateLock) { generation }
            val saved = credentials.load()
            DebugTrace.log("silentRelogin scope=" + scope + " credentials=" + (saved != null))
            if (saved == null) {
                synchronized(stateLock) {
                    if (generation != requestGeneration) throw CancellationException("会话已失效")
                    manualLoginRequired = true
                }
                throw AuthExpiredException("需要重新登录")
            }
            loginMutex.withLock {
                synchronized(stateLock) {
                    if (generation != requestGeneration) throw CancellationException("会话已失效")
                }
                // 并发请求：第一个完成续期后，其余直接复用（5 秒内的结果视为有效）
                val recently = System.currentTimeMillis() - lastReloginAt < RELOGIN_THROTTLE_MILLIS
                if (recently && isValid(scope)) return@withLock
                doRelogin(scope, saved, requestGeneration)
            }
        }
    }

    private suspend fun doRelogin(scope: Scope, saved: Pair<String, String>, requestGeneration: Long) {
        val username = saved.first
        val password = saved.second
        if (BuildConfig.DEBUG) Log.i(TAG, "silent re-login start (scope=" + scope + ")")
        DebugTrace.log("relogin start scope=" + scope)
        try {
            val ticket = casClient.login(username, password, MportalClient.CAS_SERVICE)
            mportalClient.exchangeTicket(ticket.ticket)
            val user = mportalClient.getUser()
            val staleStation = synchronized(stateLock) {
                if (generation != requestGeneration) throw CancellationException("会话已失效")
                sessionStore.saveSession(
                    username = username,
                    loginName = user.loginName.ifEmpty { username },
                    userName = user.userName,
                )
            }
            if (staleStation != null) withContext(Dispatchers.Main.immediate) {
                StationProfiles.clear(staleStation)
            }
            // 顺手重建另外两个会话；失败不阻塞（页面按缓存/空态处理，下次请求再试）
            runCatching { scheduleTokenRefresh(username, password) }
                .onFailure {
                    if (it is CancellationException) throw it
                    DebugTrace.log("relogin scheduleTokenRefresh failed: " + it.javaClass.simpleName)
                }
            synchronized(stateLock) {
                if (generation != requestGeneration) throw CancellationException("会话已失效")
            }
            runCatching { epayWarmUp(username, password) }
                .onFailure {
                    if (it is CancellationException) throw it
                    DebugTrace.log("relogin epayWarmUp failed: " + it.javaClass.simpleName)
                }
            synchronized(stateLock) {
                if (generation != requestGeneration) throw CancellationException("会话已失效")
                lastReloginAt = System.currentTimeMillis()
                manualLoginRequired = false
            }
            DebugTrace.log("relogin ok scope=" + scope)
            if (BuildConfig.DEBUG) Log.i(TAG, "silent re-login ok (scope=" + scope + ")")
        } catch (error: CasException) {
            synchronized(stateLock) {
                if (generation != requestGeneration) throw CancellationException("会话已失效")
                manualLoginRequired = true
            }
            DebugTrace.log("relogin CasException")
            if (BuildConfig.DEBUG) Log.w(TAG, "silent re-login failed")
            throw AuthExpiredException(error.message ?: "账号密码已失效，请重新登录")
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            DebugTrace.log("relogin error: " + error.javaClass.name)
            if (BuildConfig.DEBUG) {
                Log.w(TAG, "silent re-login error: " + error.javaClass.simpleName)
            }
            val friendly = when (error) {
                is java.io.IOException -> "网络不可用，请检查网络"
                else -> ErrorMessages.text(error.message) ?: error.javaClass.simpleName
            }
            throw AuthExpiredException(friendly)
        }
    }

    /** 退出登录后重置内部状态（凭据由 AuthRepository 清除） */
    fun onLogout() {
        synchronized(stateLock) {
            generation++
            manualLoginRequired = false
            lastReloginAt = 0L
        }
    }

    fun logout(clear: () -> Unit) {
        synchronized(stateLock) {
            generation++
            manualLoginRequired = false
            lastReloginAt = 0L
            clear()
        }
    }

    private fun isAuthFailure(error: Throwable): Boolean = when (error) {
        is AuthExpiredException -> true
        is ScheduleAuthExpiredException -> true
        is CasException -> true
        is MportalException -> true
        is EpayException -> error.message?.let { text ->
            text.contains("过期") || text.contains("会话") || text.contains("重新登录")
        } == true

        is DataSourceUnavailableException -> error.message?.let { text ->
            text.contains("会话") || text.contains("重新登录")
        } == true

        else -> false
    }

    private companion object {
        const val TAG = "SessionManager"

        /** 并发去重窗口：5 秒内已续期过就直接复用 */
        const val RELOGIN_THROTTLE_MILLIS = 5_000L
    }
}
