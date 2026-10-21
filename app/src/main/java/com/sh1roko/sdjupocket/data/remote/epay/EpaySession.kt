package com.sh1roko.sdjupocket.data.remote.epay

import com.sh1roko.sdjupocket.data.local.EpaySessionStore
import com.sh1roko.sdjupocket.data.remote.atrust.ATrustClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * aTrust + epay 会话编排：登录链（CAS → reportEnv → authCheck → epay CAS）只在这里跑。
 *
 * 密码只在登录时用一次、不落盘；之后靠持久化 Cookie 复用会话。
 * aTrust sid 约 30 分钟无操作失效，失效后需要用户重新登录（App 会提示）。
 */
class EpaySession(
    private val atrustClient: ATrustClient,
    private val epayClient: EpayClient,
    private val store: EpaySessionStore,
) {

    fun isReady(): Boolean = store.loggedIn

    val roomNo: String get() = store.roomNo

    fun saveRoomNo(value: String) {
        store.roomNo = value
    }

    /** 登录时预热（best-effort，失败不阻塞登录） */
    suspend fun warmUp(username: String, password: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            atrustClient.login(username, password)
            epayClient.login(username, password)
            store.loggedIn = true
            store.lastLoginAt = System.currentTimeMillis()
        }
    }

    fun clearSession() {
        store.loggedIn = false
    }
}
