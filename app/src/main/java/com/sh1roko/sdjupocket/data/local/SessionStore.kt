package com.sh1roko.sdjupocket.data.local

import android.content.Context
import androidx.core.content.edit

/** 校园账号与当前会话。导入的学习通登录状态仅保存设备密钥加密后的密文。 */
class SessionStore(context: Context) {
    private val logoutGeneration = java.util.concurrent.atomic.AtomicLong()
    val generation: Long get() = logoutGeneration.get()

    private val prefs = context.applicationContext
        .getSharedPreferences("sdjupocket_session", Context.MODE_PRIVATE)

    /** CookieJar 序列化后的快照（由 PersistentCookieJar 读写） */
    var cookieSnapshot: String
        get() = prefs.getString(KEY_COOKIE, "").orEmpty()
        set(value) = prefs.edit { putString(KEY_COOKIE, value) }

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
        prefs.edit {
            remove(KEY_IMPORTED_STUDY)
            if (linked) putString(KEY_STUDY_OWNER, owner) else remove(KEY_STUDY_OWNER)
        }
        return true
    }

    /** Saves the session and returns an old account's station profile that should be cleared. */
    @Synchronized
    fun saveSession(username: String, loginName: String, userName: String): String? {
        var staleStation: String? = null
        prefs.edit {
            if (loginName != this@SessionStore.loginName) {
                staleStation = prefs.getString(KEY_STATION_PROFILE, null)
                remove(KEY_STUDY_OWNER)
                remove(KEY_IMPORTED_STUDY)
                remove(KEY_STATION_PROFILE)
                remove(KEY_STATION_LINKED)
            }
            putString(KEY_USERNAME, username)
            putString(KEY_LOGIN_NAME, loginName)
            putString(KEY_USER_NAME, userName)
            putLong(KEY_SAVED_AT, System.currentTimeMillis())
        }
        return staleStation
    }

    @Synchronized
    fun clear() {
        logoutGeneration.incrementAndGet()
        prefs.edit { clear() }
    }

    internal val importedStudy: String?
        get() = if (studyLinked) prefs.getString(KEY_IMPORTED_STUDY, null) else null

    @Synchronized
    internal fun restoreStudy(owner: String, expectedGeneration: Long, encrypted: String): Boolean {
        if (!isLoggedIn || owner != loginName || expectedGeneration != generation || studyLinked) return false
        prefs.edit {
            putString(KEY_STUDY_OWNER, owner)
            putString(KEY_IMPORTED_STUDY, encrypted)
        }
        return true
    }

    // Random WebView profile name only. The profile owns all Taobao session material.
    internal val stationProfile: String? get() = prefs.getString(KEY_STATION_PROFILE, null)
    internal val stationLinked: Boolean get() = stationProfile != null && prefs.getBoolean(KEY_STATION_LINKED, false)

    @Synchronized
    internal fun startStationLogin(): String? {
        if (!isLoggedIn) return null
        val profile = "pickup-" + java.util.UUID.randomUUID()
        prefs.edit { putString(KEY_STATION_PROFILE, profile).remove(KEY_STATION_LINKED) }
        return profile
    }

    @Synchronized
    internal fun confirmStationLogin(profile: String): Boolean {
        if (!isLoggedIn || stationProfile != profile) return false
        prefs.edit { putBoolean(KEY_STATION_LINKED, true) }
        return true
    }

    @Synchronized
    internal fun detachStation(profile: String): Boolean {
        if (stationProfile != profile) return false
        prefs.edit { remove(KEY_STATION_LINKED).remove(KEY_STATION_PROFILE) }
        return true
    }

    private companion object {
        const val KEY_STATION_PROFILE = "station_profile"
        const val KEY_STATION_LINKED = "station_linked"
        const val KEY_IMPORTED_STUDY = "imported_study"
        const val KEY_COOKIE = "cookie_snapshot"
        const val KEY_USERNAME = "username"
        const val KEY_LOGIN_NAME = "login_name"
        const val KEY_USER_NAME = "user_name"
        const val KEY_SAVED_AT = "saved_at"
        const val KEY_STUDY_OWNER = "study_session_owner"
    }
}
