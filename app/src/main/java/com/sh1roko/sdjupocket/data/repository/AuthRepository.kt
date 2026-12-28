package com.sh1roko.sdjupocket.data.repository

import android.content.Context
import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.ElecTokenStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.model.MportalUser
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import com.sh1roko.sdjupocket.data.remote.defaultCookiesOrNull
import com.sh1roko.sdjupocket.data.remote.epay.EpaySession
import com.sh1roko.sdjupocket.data.remote.mportal.MportalClient
import com.sh1roko.sdjupocket.data.remote.mportal.PersistentCookieJar
import com.sh1roko.sdjupocket.data.remote.station.StationProfiles
import com.sh1roko.sdjupocket.data.runtime.ImportedElectricityRuntime
import com.sh1roko.sdjupocket.data.session.SessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 登录与会话仓库：CAS 登录 → 换取 mportal 会话 → 拉取学生信息 → 落盘。
 */
class AuthRepository(
    private val casClient: CasClient,
    private val mportalClient: MportalClient,
    private val sessionStore: SessionStore,
    private val cookieJar: PersistentCookieJar,
    private val scheduleRepository: ScheduleRepository,
    private val epaySession: EpaySession,
    private val credentialStore: CredentialStore,
    private val sessionManager: SessionManager,
    private val elecTokenStore: ElecTokenStore,
    private val context: Context,
) {

    val userName: String get() = sessionStore.userName
    val loginName: String get() = sessionStore.loginName

    fun isLoggedIn(): Boolean = sessionStore.isLoggedIn

    /** 登录并建立 mportal 会话（会抛出 CasException / MportalException / IOException） */
    suspend fun login(username: String, password: String): MportalUser {
        val cookieGeneration = cookieJar.currentGeneration()
        return withContext(Dispatchers.IO + cookieJar.requestContext(cookieGeneration)) {
            val ticket = casClient.login(username, password, MportalClient.CAS_SERVICE)
            mportalClient.exchangeTicket(ticket.ticket)
            val user = mportalClient.getUser()
            var staleStation: String? = null
            val saved = cookieJar.commit(cookieGeneration) {
                staleStation = sessionStore.saveSession(
                    username = username,
                    loginName = user.loginName.ifEmpty { username },
                    userName = user.userName,
                )
                credentialStore.save(username, password)
            }
            if (!saved) throw CancellationException("会话已失效")
            staleStation?.let { old ->
                withContext(Dispatchers.Main.immediate) { StationProfiles.clear(old) }
            }
            sessionManager.onLogout()
            // 顺手预热教务 idToken（课表用）；失败不阻塞登录
            scheduleRepository.warmUpToken(username, password)
            // 预热 aTrust + epay 会话（校园卡/电费真实数据用）；失败不阻塞登录，页面会提示
            epaySession.warmUp(username, password)
            user
        }
    }

    /** 刷新学生信息（会话过期会静默续期后重试） */
    suspend fun refreshUser(): MportalUser = withContext(Dispatchers.IO) {
        sessionManager.run(SessionManager.Scope.MPORTAL) { mportalClient.getUser() }
    }

    /** 是否已保存可自动续期的凭据 */
    fun hasSavedCredentials(): Boolean = credentialStore.has()

    suspend fun logout() = withContext(Dispatchers.IO) {
        val invalidated = runCatching { ImportedElectricityRuntime.invalidateSession(context) }.isSuccess
        if (!invalidated) {
            // A missing active marker prevents loading an uncleared session on the next login.
            runCatching { java.io.File(context.noBackupFilesDir, "electricity-runtime-import/active").delete() }
        }
        // 凭据 + 会话全部清除；课表本地缓存按 accountId 保留（下次登录同一账号仍可离线查看）
        sessionManager.logout {
            cookieJar.clear()
            credentialStore.clear()
            sessionStore.clear()
            elecTokenStore.clear()
            scheduleRepository.clearTokenState()
            epaySession.clearSession()
        }
        val browserAvailable = withContext(Dispatchers.Main.immediate) {
            // A mounted study page owns its cleanup through AndroidView.onRelease.
            val token = Any()
            val cookies = defaultCookiesOrNull()
            if (cookies != null && sessionStore.studyBrowser.acquire(token)) {
                sessionStore.studyBrowser.clear(token) { done ->
                    cookies.removeAllCookies { done() }
                }
            }
            StationProfiles.clearAll()
            cookies != null
        }
        val runtime = ImportedElectricityRuntime(context)
        val cleared = try {
            ImportedElectricityRuntime.operations.withLock { runtime.clearSession() }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The persisted invalidation forces cleanup before the next runtime initialization.
            false
        } finally {
            runtime.close()
        }
        // No runtime or token owner is left after logout; stop the background renewal.
        com.sh1roko.sdjupocket.data.runtime.ElectricityRenewalScheduler.refresh(context)
        cleared && browserAvailable
    }
}
