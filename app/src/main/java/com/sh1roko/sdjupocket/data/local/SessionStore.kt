package com.sh1roko.sdjupocket.data.local

import android.content.Context

/**
 * 会话持久化（SharedPreferences）。
 *
 * 目前只保存「学号 + 姓名 + mportal cookie」，重启 App 免登录。
 * TODO(安全)：密码尚未保存（因此服务端会话过期后需要重新登录）；
 *            后续可接入 Android Keystore 加密保存密码，实现静默重登。
 * TODO(多账号)：预留 accountId 维度，后续把 key 改为按 accountId 命名空间存储。
 */
class SessionStore(context: Context) {
    private val logoutGeneration = java.util.concurrent.atomic.AtomicLong()
    val generation: Long get() = logoutGeneration.get()

    private val prefs = context.applicationContext
        .getSharedPreferences("sdjupocket_session", Context.MODE_PRIVATE)

    /** CookieJar 序列化后的快照（由 PersistentCookieJar 读写） */
    var cookieSnapshot: String
        get() = prefs.getString(KEY_COOKIE, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_COOKIE, value).apply()

    val username: String
        get() = prefs.getString(KEY_USERNAME, "").orEmpty()

    val loginName: String
        get() = prefs.getString(KEY_LOGIN_NAME, "").orEmpty()

    val userName: String
        get() = prefs.getString(KEY_USER_NAME, "").orEmpty()

    val isLoggedIn: Boolean
        get() = loginName.isNotEmpty() && cookieSnapshot.isNotEmpty()

    val studyLinked: Boolean
        get() = loginName.isNotBlank() && prefs.getString(KEY_STUDY_OWNER, null) == loginName

    @Synchronized
    fun setStudyLinked(linked: Boolean, owner: String, expectedGeneration: Long): Boolean {
        if (expectedGeneration != generation || owner.isBlank() || owner != loginName) return false
        val editor = prefs.edit()
        if (linked) editor.putString(KEY_STUDY_OWNER, owner) else editor.remove(KEY_STUDY_OWNER)
        editor.apply()
        return true
    }

    fun saveSession(username: String, loginName: String, userName: String) {
        prefs.edit()
            .putString(KEY_USERNAME, username)
            .putString(KEY_LOGIN_NAME, loginName)
            .putString(KEY_USER_NAME, userName)
            .putLong(KEY_SAVED_AT, System.currentTimeMillis())
            .apply()
    }

    @Synchronized
    fun clear() {
        logoutGeneration.incrementAndGet()
        prefs.edit().clear().apply()
    }

    private companion object {
        const val KEY_COOKIE = "cookie_snapshot"
        const val KEY_USERNAME = "username"
        const val KEY_LOGIN_NAME = "login_name"
        const val KEY_USER_NAME = "user_name"
        const val KEY_SAVED_AT = "saved_at"
        const val KEY_STUDY_OWNER = "study_session_owner"
    }
}
