package com.sh1roko.sdjupocket.data.local

import com.sh1roko.sdjupocket.data.session.StudyBrowserGate
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.sh1roko.sdjupocket.data.session.AccountLifetime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 校园账号与当前会话。学习通密码和独立会话仅保存设备密钥加密后的密文。 */
class SessionStore(context: Context) {
    internal val accounts = AccountLifetime(this)
    val generation: Long get() = accounts.generation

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
        get() = loginName.isNotBlank() && cookieSnapshot.isNotBlank()

    internal class WindowIdentity(val owner: String, val restorationId: String)

    /** In-process generations guard writes. Android may restore UI in another process, so the
     * UI namespace lasts for this sign-in only, including cookie renewals and app upgrades. */
    @Synchronized
    internal fun admittedWindow(expected: Long): WindowIdentity? {
        val owner = loginName
        if (generation != expected || owner.isBlank() || cookieSnapshot.isBlank()) return null
        val id = prefs.getString(KEY_WINDOW_ID, null) ?: java.util.UUID.randomUUID().toString().also {
            prefs.edit { putString(KEY_WINDOW_ID, it) }
        }
        return WindowIdentity(owner, id)
    }

    val studyLinked: Boolean
        get() = loginName.isNotBlank() && prefs.getString(KEY_STUDY_OWNER, null) == loginName

    // A different learning identity can be bound without changing the campus login.
    // Token renewal for the same credentials deliberately keeps this revision.
    internal val studyBrowser = StudyBrowserGate()
    private val studyChanges = MutableStateFlow(0L)
    internal val studyRevisions = studyChanges.asStateFlow()

    // One ticket per fetch, shared across windows. Relinking the same campus account
    // must also invalidate responses from the previous learning account.
    private var studyRequest: Any? = null

    @Synchronized
    internal fun beginStudyRefresh(owner: String, expectedGeneration: Long, revision: Long): Any? {
        if (revision != studyChanges.value) return null
        if (generation != expectedGeneration || loginName != owner || !isLoggedIn || !studyLinked) return null
        return Any().also { studyRequest = it }
    }

    @Synchronized
    internal fun saveStudyReminders(owner: String, expectedGeneration: Long, ticket: Any, snapshot: String?) {
        if (ticket !== studyRequest || generation != expectedGeneration || loginName != owner ||
            !isLoggedIn || !studyLinked) return
        studyRequest = null
        prefs.edit { putString(KEY_STUDY_REMINDERS, snapshot) }
        CampusDataChanges.notifyChanged()
    }

    internal val studyReminders: String?
        @Synchronized get() = if (studyLinked && isLoggedIn) prefs.getString(KEY_STUDY_REMINDERS, null) else null

    private fun SharedPreferences.Editor.clearStudyReminders() {
        studyRequest = null
        remove(KEY_STUDY_REMINDERS)
    }

    @Synchronized
    internal fun replaceStudyWebSession(
        cookies: String?, owner: String, expectedGeneration: Long, revision: Long,
    ): Boolean {
        if (cookies != null && (cookies.isBlank() || !isLoggedIn)) return false
        if (revision != studyChanges.value) return false
        if (expectedGeneration != generation || owner.isBlank() || owner != loginName) return false
        prefs.edit {
            clearStudyReminders()
            remove(KEY_STUDY_PASSWORD)
            remove(KEY_STUDY_PAUSED)
            putString(KEY_IMPORTED_STUDY, cookies)
            if (cookies != null) putString(KEY_STUDY_OWNER, owner) else remove(KEY_STUDY_OWNER)
        }
        studyChanges.value++
        CampusDataChanges.notifyChanged()
        return true
    }

    // Process-lifetime cache invalidators only. Never capture screens or do I/O here.
    private val invalidators = mutableListOf<() -> Unit>()

    @Synchronized
    internal fun onIdentityChanged(clear: () -> Unit) {
        invalidators += clear
    }

    /** Called only when publishing a verified identity, under the account lifetime lock. */
    @Synchronized
    internal fun saveSession(username: String, loginName: String, userName: String) {
        val changed = loginName != this.loginName
        prefs.edit {
            if (changed) {
                remove(KEY_WINDOW_ID)
                clearStudyReminders()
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
        if (changed) publishStation()
        CampusDataChanges.notifyChanged()
    }

    @Synchronized
    internal fun clearIdentity() {
        studyRequest = null
        prefs.edit { clear() }
        publishStation()
        invalidators.forEach { it() }
        CampusDataChanges.notifyChanged()
    }

    internal val importedStudy: String?
        get() = if (studyLinked) prefs.getString(KEY_IMPORTED_STUDY, null) else null

    internal val hasStudyPassword get() = prefs.contains(KEY_STUDY_PASSWORD)
    internal val canRenewStudy get() = hasStudyPassword && !prefs.getBoolean(KEY_STUDY_PAUSED, false)

    @Synchronized
    internal fun studyPassword(owner: String, expectedGeneration: Long, revision: Long): String? =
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
            clearStudyReminders()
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
            clearStudyReminders()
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

    // The browser owns all Taobao session material. Every transition gets a fresh token,
    // even if a cancelled attempt returns to the same unlinked state.
    internal class StationAccount(val profile: String?, val linked: Boolean) {
        val activeProfile get() = profile?.takeIf { linked }
    }

    private fun stationAccount(): StationAccount {
        val profile = prefs.getString(KEY_STATION_PROFILE, null)
        return StationAccount(profile, profile != null && prefs.getBoolean(KEY_STATION_LINKED, false))
    }

    private val stationChanges = MutableStateFlow(stationAccount())
    internal val stationAccounts = stationChanges.asStateFlow()
    internal val stationProfile: String? get() = stationChanges.value.profile
    internal val stationLinked: Boolean get() = stationChanges.value.linked
    private fun publishStation() { stationChanges.value = stationAccount() }

    @Synchronized
    internal fun startStationLogin(expected: StationAccount): String? {
        if (!isLoggedIn || stationChanges.value !== expected || expected.linked) return null
        val profile = "pickup-" + java.util.UUID.randomUUID()
        prefs.edit { putString(KEY_STATION_PROFILE, profile).remove(KEY_STATION_LINKED) }
        publishStation()
        return profile
    }

    @Synchronized
    internal fun confirmStationLogin(profile: String): Boolean {
        if (!isLoggedIn || stationProfile != profile || stationLinked) return false
        prefs.edit { putBoolean(KEY_STATION_LINKED, true) }
        publishStation()
        return true
    }

    @Synchronized
    internal fun detachStation(profile: String, linked: Boolean = true): Boolean {
        if (stationProfile != profile || stationLinked != linked) return false
        prefs.edit { remove(KEY_STATION_LINKED).remove(KEY_STATION_PROFILE) }
        publishStation()
        return true
    }

    private companion object {
        const val KEY_STUDY_REMINDERS = "study_reminders_v1"
        const val KEY_STATION_PROFILE = "station_profile"
        const val KEY_STATION_LINKED = "station_linked"
        const val KEY_STUDY_PASSWORD = "study_password"
        const val KEY_STUDY_PAUSED = "study_paused"
        const val KEY_IMPORTED_STUDY = "imported_study"
        const val KEY_WINDOW_ID = "window_instance"
        const val KEY_COOKIE = "cookie_snapshot"
        const val KEY_USERNAME = "username"
        const val KEY_LOGIN_NAME = "login_name"
        const val KEY_USER_NAME = "user_name"
        const val KEY_SAVED_AT = "saved_at"
        const val KEY_STUDY_OWNER = "study_session_owner"
    }
}
