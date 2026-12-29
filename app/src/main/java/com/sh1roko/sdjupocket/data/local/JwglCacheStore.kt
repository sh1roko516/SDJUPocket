package com.sh1roko.sdjupocket.data.local

import android.content.Context
import androidx.core.content.edit
import com.sh1roko.sdjupocket.school.SchoolId

/** Current SDJU session, per-school term preferences and the read-only pre-SQLite timetable. */
class JwglCacheStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("sdjupocket_jwgl", Context.MODE_PRIVATE)

    val tokenOwner: String get() = prefs.getString(KEY_OWNER, null).orEmpty()

    val idToken: String
        get() = prefs.getString(KEY_TOKEN, "").orEmpty()

    val idTokenExpiresAt: Long
        get() = prefs.getLong(KEY_TOKEN_EXPIRES_AT, 0L)

    // Only the original school may migrate these values. All new schedules live in SQLite.
    val scheduleRaw: String get() = prefs.getString(KEY_SCHEDULE_RAW, "").orEmpty()
    val scheduleAccount: String get() = prefs.getString(KEY_SCHEDULE_ACCOUNT, "").orEmpty()
    val scheduleSavedAt: Long get() = prefs.getLong(KEY_SCHEDULE_SAVED_AT, 0L)

    // Keep the original name byte for byte. The other namespace starts outside the
    // legacy prefix, even if a campus login contains slashes or underscores.
    private fun termKey(school: SchoolId, owner: String) =
        if (school == SchoolId.Sdju) "selected_term_$owner" else "school/${school.value}/selected_term_$owner"

    // An explicit preview survives a restart, but never carries over into the next term.
    internal fun selectedTerm(school: SchoolId, owner: String, current: String): String =
        prefs.getString(termKey(school, owner), null).orEmpty()
            .takeIf { it.startsWith("$current/") }?.substringAfter('/').orEmpty()

    internal fun selectTerm(school: SchoolId, owner: String, current: String, selection: String) {
        prefs.edit { putString(termKey(school, owner), "$current/$selection") }
    }

    fun saveToken(token: String, expiresAtMillis: Long, owner: String) {
        prefs.edit {
            putString(KEY_OWNER, owner)
            putString(KEY_TOKEN, token)
            putLong(KEY_TOKEN_EXPIRES_AT, expiresAtMillis)
        }
    }

    /** Clearing the login must leave cached lessons and term preferences intact. */
    fun clearToken() {
        prefs.edit {
            remove(KEY_OWNER)
            remove(KEY_TOKEN)
            remove(KEY_TOKEN_EXPIRES_AT)
        }
    }

    private companion object {
        const val KEY_OWNER = "id_token_owner"
        const val KEY_TOKEN = "id_token"
        const val KEY_TOKEN_EXPIRES_AT = "id_token_expires_at"
        const val KEY_SCHEDULE_RAW = "schedule_raw"
        const val KEY_SCHEDULE_ACCOUNT = "schedule_account"
        const val KEY_SCHEDULE_SAVED_AT = "schedule_saved_at"
    }
}
