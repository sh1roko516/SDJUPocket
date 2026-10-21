package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.model.MportalUser
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import com.sh1roko.sdjupocket.data.remote.mportal.MportalClient
import com.sh1roko.sdjupocket.data.remote.epay.EpaySession
import com.sh1roko.sdjupocket.data.remote.mportal.PersistentCookieJar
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
        // 顺手预热教务 idToken（课表用）；失败不阻塞登录
        scheduleRepository.warmUpToken(username, password)
        // 预热 aTrust + epay 会话（校园卡/电费真实数据用）；失败不阻塞登录，页面会提示
        epaySession.warmUp(username, password)
        user
    }

    /** 刷新学生信息（会话失效会抛异常） */
    suspend fun refreshUser(): MportalUser = withContext(Dispatchers.IO) { mportalClient.getUser() }

    fun logout() {
        sessionStore.clear()
        cookieJar.clear()
        scheduleRepository.clear()
        epaySession.clearSession()
    }
}
