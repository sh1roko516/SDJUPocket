package com.sh1roko.sdjupocket.data.local

import android.content.Context
import androidx.core.content.edit

/**
 * 教务侧缓存：idToken（含过期时间）+ 原始课表 JSON（按账号缓存）。
 * 读写都在 SharedPreferences，避免引入新依赖。
 */
class JwglCacheStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("sdjupocket_jwgl", Context.MODE_PRIVATE)

    var idToken: String
        get() = prefs.getString(KEY_TOKEN, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_TOKEN, value).apply()

    var idTokenExpiresAt: Long
        get() = prefs.getLong(KEY_TOKEN_EXPIRES_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_TOKEN_EXPIRES_AT, value).apply()

    var scheduleRaw: String
        get() = prefs.getString(KEY_SCHEDULE_RAW, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_SCHEDULE_RAW, value).apply()

    var scheduleAccount: String
        get() = prefs.getString(KEY_SCHEDULE_ACCOUNT, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_SCHEDULE_ACCOUNT, value).apply()

    var scheduleSavedAt: Long
        get() = prefs.getLong(KEY_SCHEDULE_SAVED_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_SCHEDULE_SAVED_AT, value).apply()

    // An explicit preview survives a restart, but never carries over into the next term.
    fun selectedTerm(owner: String, current: String): Int? =
        prefs.getString("selected_term_$owner", null)?.split('/')?.let {
            if (it.firstOrNull() == current) it.getOrNull(1)?.toIntOrNull()?.takeIf { n -> n in 1..2 } else null
        }

    fun selectTerm(owner: String, current: String, number: Int) {
        prefs.edit { putString("selected_term_$owner", "$current/$number") }
    }

    fun saveToken(token: String, expiresAtMillis: Long) {
        prefs.edit()
            .putString(KEY_TOKEN, token)
            .putLong(KEY_TOKEN_EXPIRES_AT, expiresAtMillis)
            .apply()
    }

    fun saveSchedule(account: String, raw: String) {
        prefs.edit()
            .putString(KEY_SCHEDULE_ACCOUNT, account)
            .putString(KEY_SCHEDULE_RAW, raw)
            .putLong(KEY_SCHEDULE_SAVED_AT, System.currentTimeMillis())
            .apply()
    }

    /** 只清 idToken（退出登录用；课表缓存保留） */
    fun clearToken() {
        prefs.edit().remove(KEY_TOKEN).remove(KEY_TOKEN_EXPIRES_AT).apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private companion object {
        const val KEY_TOKEN = "id_token"
        const val KEY_TOKEN_EXPIRES_AT = "id_token_expires_at"
        const val KEY_SCHEDULE_RAW = "schedule_raw"
        const val KEY_SCHEDULE_ACCOUNT = "schedule_account"
        const val KEY_SCHEDULE_SAVED_AT = "schedule_saved_at"
    }
}
