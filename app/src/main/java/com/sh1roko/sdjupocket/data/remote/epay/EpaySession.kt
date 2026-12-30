package com.sh1roko.sdjupocket.data.remote.epay

import com.sh1roko.sdjupocket.data.local.EpaySessionStore
import com.sh1roko.sdjupocket.data.remote.atrust.ATrustClient
import com.sh1roko.sdjupocket.data.remote.atrust.ManualCookieStore
import com.sh1roko.sdjupocket.school.SchoolSources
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
    private val activeOwner: () -> String,
) {

    /**
     * 就绪判定 = 标记已登录 **且** 手写表里确实有 card 域会话 cookie。
     * 只用标记会误判：旧版本（CookieJar 时代）标记过 loggedIn，但新表里没有 sdp_app_session，
     * 这时页面会一直报「未找到余额字段」，不如明确要求重新登录。
     */
    fun isReady(): Boolean {
        val owner = activeOwner()
        if (owner.isBlank() || owner != store.owner || !store.loggedIn) return false
        if (!cookieStore.hasCardSession()) {
            android.util.Log.w(TAG, "isReady=false: no valid card-domain session cookie, need re-login")
            return false
        }
        return true
    }

    val roomNo: String get() = store.roomNo
    internal fun readRoomNo() = store.readRoomNo()

    internal fun saveRoomNo(value: String, expectedGeneration: Long) = store.saveRoomNo(value, expectedGeneration)

    internal fun requestContext() = cookieStore.requestContext(cookieStore.currentGeneration())

    /** 登录时预热（best-effort，失败不阻塞登录） */
    internal suspend fun warmUp(username: String, password: String, visit: SchoolSources.Visit<*>): Result<Unit> {
        val generation = cookieStore.requestGeneration()
        val owner = activeOwner()
        if (owner.isBlank()) throw CancellationException("校园账号已切换")
        return withContext(Dispatchers.IO + cookieStore.requestContext(generation)) {
            runCatching {
                visit.check()
                visit.commit {
                    if (!cookieStore.prepare(generation, owner)) throw CancellationException("会话已失效")
                }
                android.util.Log.i(TAG, "warmUp: start")
                atrustClient.login(username, password)
                android.util.Log.i(TAG, "warmUp: aTrust ok")
                visit.check()
                epayClient.login(username, password)
                android.util.Log.i(TAG, "warmUp: epay ok")
                val saved = visit.commit {
                    cookieStore.commit(generation) {
                        if (owner != activeOwner()) throw CancellationException("校园账号已切换")
                        store.markLoggedIn(owner)
                    }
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
    }

    fun clearSession() {
        cookieStore.clear { store.invalidateLogin() }
    }
}
