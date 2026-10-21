package com.sh1roko.sdjupocket.data.local

import android.content.Context

/**
 * aTrust / epay 会话状态。
 *
 * Cookie（sid / sdp_app_session-443 / JSESSIONID / CASTGC）统一存在 mportal 的
 * [com.sh1roko.sdjupocket.data.remote.mportal.PersistentCookieJar]（按域名分键），
 * 这里只记「是否已走过完整登录链」和上次登录时间，避免每次进页面都重跑 CAS。
 */
class EpaySessionStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("sdjupocket_epay", Context.MODE_PRIVATE)

    var loggedIn: Boolean
        get() = prefs.getBoolean(KEY_LOGGED_IN, false)
        set(value) = prefs.edit().putBoolean(KEY_LOGGED_IN, value).apply()

    var lastLoginAt: Long
        get() = prefs.getLong(KEY_LAST_LOGIN_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_LOGIN_AT, value).apply()

    /** 宿舍房间号（电费查询用），空串表示未填写 */
    var roomNo: String
        get() = prefs.getString(KEY_ROOM_NO, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_ROOM_NO, value.trim()).apply()

    fun clear() {
        prefs.edit().clear().apply()
    }

    private companion object {
        const val KEY_LOGGED_IN = "logged_in"
        const val KEY_LAST_LOGIN_AT = "last_login_at"
        const val KEY_ROOM_NO = "room_no"
    }
}
