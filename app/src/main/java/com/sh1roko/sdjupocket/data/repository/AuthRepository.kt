package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.model.MportalUser
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import com.sh1roko.sdjupocket.data.remote.mportal.MportalClient
import com.sh1roko.sdjupocket.data.remote.epay.EpaySession
import com.sh1roko.sdjupocket.data.remote.mportal.PersistentCookieJar
import com.sh1roko.sdjupocket.data.session.SessionManager
import kotlinx.coroutines.Dispatchers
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
) {

    val userName: String get() = sessionStore.userName
    val loginName: String get() = sessionStore.loginName

    fun isLoggedIn(): Boolean = sessionStore.isLoggedIn

    /** 登录并建立 mportal 会话（会抛出 CasException / MportalException / IOException） */
    suspend fun login(username: String, password: String): MportalUser = withContext(Dispatchers.IO) {
        val ticket = casClient.login(username, password, MportalClient.CAS_SERVICE)
        mportalClient.exchangeTicket(ticket.ticket)
        val user = mportalClient.getUser()
        sessionStore.saveSession(
            username = username,
            loginName = user.loginName.ifEmpty { username },
            userName = user.userName,
        )
        // 首次登录成功后用 Android Keystore 加密保存凭据，供会话过期时静默续期
        credentialStore.save(username, password)
        sessionManager.onLogout()
        // 顺手预热教务 idToken（课表用）；失败不阻塞登录
        scheduleRepository.warmUpToken(username, password)
        // 预热 aTrust + epay 会话（校园卡/电费真实数据用）；失败不阻塞登录，页面会提示
        epaySession.warmUp(username, password)
        user
    }

    /** 刷新学生信息（会话过期会静默续期后重试） */
    suspend fun refreshUser(): MportalUser = withContext(Dispatchers.IO) {
        sessionManager.run(SessionManager.Scope.MPORTAL) { mportalClient.getUser() }
    }

    /** 是否已保存可自动续期的凭据 */
    fun hasSavedCredentials(): Boolean = credentialStore.has()

    fun logout() {
        // 凭据 + 会话全部清除；课表本地缓存按 accountId 保留（下次登录同一账号仍可离线查看）
        credentialStore.clear()
        sessionStore.clear()
        cookieJar.clear()
        scheduleRepository.clearTokenState()
        epaySession.clearSession()
        sessionManager.onLogout()
    }
}
