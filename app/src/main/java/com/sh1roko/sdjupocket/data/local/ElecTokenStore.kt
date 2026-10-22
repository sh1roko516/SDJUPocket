package com.sh1roko.sdjupocket.data.local

import android.content.Context

/**
 * 电机一卡通 电费令牌 + LSPosed 模块心跳存储（M9b）。
 *
 * token 来自微信小程序 wx.login code 换取（由 LSPosed 模块 hook 微信后通过广播发来），
 * 有效期约 2 小时；这里只做明文保存与过期判断（token 本身是短期凭据，且只在本机使用）。
 */
class ElecTokenStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("sdjupocket_elec", Context.MODE_PRIVATE)

    enum class TokenStatus { MISSING, EXPIRED, VALID }

    var token: String
        get() = prefs.getString(KEY_TOKEN, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_TOKEN, value).apply()

    /** 过期时间（epoch millis） */
    var expiresAt: Long
        get() = prefs.getLong(KEY_EXPIRES_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_EXPIRES_AT, value).apply()

    /** 最近一次收到模块心跳/凭据广播的时间（epoch millis） */
    var lastModuleSeenAt: Long
        get() = prefs.getLong(KEY_MODULE_SEEN_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_MODULE_SEEN_AT, value).apply()

    /** 防重放：最近一次接受的广播 ts */
    var lastBroadcastTs: Long
        get() = prefs.getLong(KEY_LAST_TS, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_TS, value).apply()

    /**
     * 最近一次接受的签名。模块会同时走广播 + Provider 两条通道（同一 payload/ts），
     * 用 (ts, sig) 判断「同一条消息的重复投递」并幂等忽略，而不是当重放拒绝。
     */
    var lastBroadcastSig: String
        get() = prefs.getString(KEY_LAST_SIG, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_LAST_SIG, value).apply()

    /** 最近一次换 token 失败原因（UI 展示） */
    var lastError: String
        get() = prefs.getString(KEY_LAST_ERROR, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_LAST_ERROR, value).apply()

    /** 根据房间号推导的流水 ssdm（如 22#214），查询成功后缓存 */
    var lastSsdm: String
        get() = prefs.getString(KEY_LAST_SSDM, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_LAST_SSDM, value).apply()

    fun saveToken(value: String, expiresAtMillis: Long) {
        prefs.edit()
            .putString(KEY_TOKEN, value)
            .putLong(KEY_EXPIRES_AT, expiresAtMillis)
            .putString(KEY_LAST_ERROR, "")
            .apply()
    }

    fun tokenStatus(now: Long = System.currentTimeMillis()): TokenStatus {
        val value = token
        if (value.isEmpty()) return TokenStatus.MISSING
        if (expiresAt <= now) return TokenStatus.EXPIRED
        return TokenStatus.VALID
    }

    /** 模块心跳 5 分钟内有效 */
    fun isModuleActive(now: Long = System.currentTimeMillis()): Boolean {
        val seen = lastModuleSeenAt
        return seen > 0L && now - seen <= MODULE_ACTIVE_WINDOW_MILLIS
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        const val MODULE_ACTIVE_WINDOW_MILLIS = 5L * 60L * 1000L
        private const val KEY_TOKEN = "token"
        private const val KEY_EXPIRES_AT = "expires_at"
        private const val KEY_MODULE_SEEN_AT = "module_seen_at"
        private const val KEY_LAST_TS = "last_broadcast_ts"
        private const val KEY_LAST_SIG = "last_broadcast_sig"
        private const val KEY_LAST_ERROR = "last_error"
        private const val KEY_LAST_SSDM = "last_ssdm"
    }
}
