package com.sh1roko.sdjupocket.data.remote.epay

import com.sh1roko.sdjupocket.data.local.EpaySessionStore
import com.sh1roko.sdjupocket.data.remote.atrust.ATrustClient
import com.sh1roko.sdjupocket.data.remote.atrust.ManualCookieStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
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
    private val cookieStore: ManualCookieStore,
) {

    /**
     * 就绪判定 = 标记已登录 **且** 手写表里确实有 card 域会话 cookie。
     * 只用标记会误判：旧版本（CookieJar 时代）标记过 loggedIn，但新表里没有 sdp_app_session，
     * 这时页面会一直报「未找到余额字段」，不如明确要求重新登录。
     */
    fun isReady(): Boolean {
        if (!store.loggedIn) return false
        if (!cookieStore.hasCardSession()) {
            android.util.Log.w(TAG, "isReady=false: no valid card-domain session cookie, need re-login")
            store.loggedIn = false
            return false
        }
        return true
    }

    val roomNo: String get() = store.roomNo

    fun saveRoomNo(value: String) {
        store.roomNo = value
    }

    /** 登录时预热（best-effort，失败不阻塞登录） */
    suspend fun warmUp(username: String, password: String): Result<Unit> {
        val generation = cookieStore.currentGeneration()
        return withContext(Dispatchers.IO + cookieStore.requestContext(generation)) {
            runCatching {
                android.util.Log.i(TAG, "warmUp: start")
                atrustClient.login(username, password)
                android.util.Log.i(TAG, "warmUp: aTrust ok")
                epayClient.login(username, password)
                android.util.Log.i(TAG, "warmUp: epay ok")
                val saved = cookieStore.commit(generation) {
                    store.loggedIn = true
                    store.lastLoginAt = System.currentTimeMillis()
                }
                if (!saved) throw CancellationException("会话已失效")
            }.onFailure { error ->
                if (error is CancellationException) throw error
                android.util.Log.w(TAG, "warmUp failed: " + error.javaClass.simpleName)
            }
        }
    }

    private companion object {
        const val TAG = "EpaySession"
        const val CARD_HOST = "card.sdju.edu.cn"
    }

    fun clearSession() {
        cookieStore.clear { store.loggedIn = false }
    }
}
