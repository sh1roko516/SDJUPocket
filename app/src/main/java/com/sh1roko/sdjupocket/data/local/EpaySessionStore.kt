package com.sh1roko.sdjupocket.data.local

import android.content.Context
import androidx.core.content.edit

/**
 * aTrust / epay 会话状态。
 *
 * Cookie 不再走 OkHttp CookieJar，而是由 [com.sh1roko.sdjupocket.data.remote.atrust.ManualCookieStore]
 * 手写表（host -> name -> value）管理；这里只存它的序列化快照 + 是否已登录 + 房间号。
 */
class EpaySessionStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("sdjupocket_epay", Context.MODE_PRIVATE)

    val owner: String get() = prefs.getString(KEY_OWNER, "").orEmpty()
    val loggedIn: Boolean get() = prefs.getBoolean(KEY_LOGGED_IN, false)

    fun markLoggedIn(account: String) {
        prefs.edit {
            putString(KEY_OWNER, account)
            putBoolean(KEY_LOGGED_IN, true)
            putLong(KEY_LAST_LOGIN_AT, System.currentTimeMillis())
        }
    }

    fun invalidateLogin() {
        prefs.edit {
            remove(KEY_OWNER)
            remove(KEY_LOGGED_IN)
            remove(KEY_LAST_LOGIN_AT)
        }
    }

    /** 手写 cookie 表快照：每行 host<TAB>name<TAB>value */
    var cookieSnapshot: String
        get() = prefs.getString(KEY_COOKIE_SNAPSHOT, "").orEmpty()
        set(value) = prefs.edit { putString(KEY_COOKIE_SNAPSHOT, value) }

    /** 宿舍房间号（电费查询用），空串表示未填写 */
    var roomNo: String
        get() = prefs.getString(KEY_ROOM_NO, "").orEmpty()
        set(value) {
            prefs.edit { putString(KEY_ROOM_NO, value.trim()) }
            CampusDataChanges.notifyChanged()
        }

    fun clear() {
        prefs.edit { clear() }
        CampusDataChanges.notifyChanged()
    }

    private companion object {
        const val KEY_OWNER = "session_owner"
        const val KEY_LOGGED_IN = "logged_in"
        const val KEY_LAST_LOGIN_AT = "last_login_at"
        const val KEY_ROOM_NO = "room_no"
        const val KEY_COOKIE_SNAPSHOT = "cookie_snapshot"
    }
}
