package com.sh1roko.sdjupocket.data.local

import android.content.Context
import androidx.core.content.edit
import com.sh1roko.sdjupocket.data.session.StudyBrowserGate
import com.sh1roko.sdjupocket.data.session.StudyRenewalGate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 校园账号与当前会话。学习通密码和独立会话仅保存设备密钥加密后的密文。 */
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

    internal val studyBrowser = StudyBrowserGate()
    internal val studyRenewals = StudyRenewalGate()
    private val studyChanges = MutableStateFlow(0L)
    internal val studyRevisions = studyChanges.asStateFlow()

    @Synchronized
    internal fun replaceStudyWebSession(
        cookies: String?, owner: String, expectedGeneration: Long, revision: Long,
    ): Boolean {
        if (cookies != null && (cookies.isBlank() || !isLoggedIn)) return false
        if (revision != studyChanges.value) return false
        if (expectedGeneration != generation || owner.isBlank() || owner != loginName) return false
        prefs.edit {
            remove(KEY_STUDY_PASSWORD)
            remove(KEY_STUDY_PAUSED)
            putString(KEY_IMPORTED_STUDY, cookies)
            if (cookies != null) putString(KEY_STUDY_OWNER, owner) else remove(KEY_STUDY_OWNER)
        }
        studyChanges.value++
        CampusDataChanges.notifyChanged()
        return true
    }

    /** Saves the session and returns an old account's station profile that should be cleared. */
    @Synchronized
    fun saveSession(username: String, loginName: String, userName: String): String? {
        var staleStation: String? = null
        val switching = loginName != this.loginName
        prefs.edit {
            if (switching) {
                staleStation = prefs.getString(KEY_STATION_PROFILE, null)
                remove(KEY_STUDY_OWNER)
                remove(KEY_IMPORTED_STUDY)
                remove(KEY_STUDY_PASSWORD)
                remove(KEY_STUDY_PAUSED)
                remove(KEY_STATION_PROFILE)
                remove(KEY_STATION_LINKED)
            }
            putString(KEY_USERNAME, username)
            putString(KEY_LOGIN_NAME, loginName)
            putString(KEY_USER_NAME, userName)
            putLong(KEY_SAVED_AT, System.currentTimeMillis())
        }
        if (switching) studyChanges.value++
        CampusDataChanges.notifyChanged()
        return staleStation
    }

    @Synchronized
    fun clear() {
        logoutGeneration.incrementAndGet()
        prefs.edit { clear() }
        studyChanges.value++
        CampusDataChanges.notifyChanged()
    }

    internal val importedStudy: String?
        get() = if (studyLinked) prefs.getString(KEY_IMPORTED_STUDY, null) else null

    internal val hasStudyPassword get() = prefs.contains(KEY_STUDY_PASSWORD)
    internal val canRenewStudy get() = hasStudyPassword && !prefs.getBoolean(KEY_STUDY_PAUSED, false)

    @Synchronized
    internal fun studyPassword(owner: String, expectedGeneration: Long, revision: Long = studyRevisions.value): String? =
        if (studyChanges.value == revision && isLoggedIn && owner == loginName && generation == expectedGeneration) {
            prefs.getString(KEY_STUDY_PASSWORD, null)
        } else null

    @Synchronized
    internal fun saveStudyLogin(
        owner: String, expectedGeneration: Long, revision: Long,
        password: String, cookies: String, renewing: Boolean,
    ): Boolean {
        if (revision != studyChanges.value || (renewing && !canRenewStudy)) return false
        if (!isLoggedIn || owner != loginName || expectedGeneration != generation) return false
        prefs.edit {
            putString(KEY_STUDY_OWNER, owner)
            putString(KEY_IMPORTED_STUDY, cookies)
            putString(KEY_STUDY_PASSWORD, password)
            remove(KEY_STUDY_PAUSED)
        }
        if (!renewing) studyChanges.value++
        CampusDataChanges.notifyChanged()
        return true
    }

    @Synchronized
    internal fun pauseStudyRenewal(owner: String, expectedGeneration: Long, revision: Long): Boolean {
        if (revision != studyChanges.value || owner != loginName || expectedGeneration != generation || !hasStudyPassword) {
            return false
        }
        prefs.edit { putBoolean(KEY_STUDY_PAUSED, true) }
        return true
    }

    @Synchronized
    internal fun expireStudy(owner: String, expectedGeneration: Long, revision: Long, pause: Boolean): Boolean {
        if (revision != studyChanges.value || owner != loginName || expectedGeneration != generation) return false
        prefs.edit {
            remove(KEY_STUDY_OWNER)
            remove(KEY_IMPORTED_STUDY)
            if (pause && hasStudyPassword) putBoolean(KEY_STUDY_PAUSED, true)
        }
        if (pause) studyChanges.value++
        CampusDataChanges.notifyChanged()
        return true
    }

    @Synchronized
    internal fun restoreStudy(owner: String, expectedGeneration: Long, encrypted: String): Boolean {
        if (!isLoggedIn || owner != loginName || expectedGeneration != generation || studyLinked || hasStudyPassword) return false
        prefs.edit {
            putString(KEY_STUDY_PASSWORD, encrypted)
            remove(KEY_STUDY_PAUSED)
        }
        studyChanges.value++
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
        const val KEY_STUDY_PASSWORD = "study_password"
        const val KEY_STUDY_PAUSED = "study_paused"
        const val KEY_IMPORTED_STUDY = "imported_study"
        const val KEY_COOKIE = "cookie_snapshot"
        const val KEY_USERNAME = "username"
        const val KEY_LOGIN_NAME = "login_name"
        const val KEY_USER_NAME = "user_name"
        const val KEY_SAVED_AT = "saved_at"
        const val KEY_STUDY_OWNER = "study_session_owner"
    }
}
