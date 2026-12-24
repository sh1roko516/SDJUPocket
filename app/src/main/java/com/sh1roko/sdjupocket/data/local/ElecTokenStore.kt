package com.sh1roko.sdjupocket.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

/**
 * 电机一卡通 电费令牌 + LSPosed 模块心跳存储（M9b）。
 *
 * token 来自微信小程序 wx.login code 换取（由 LSPosed 模块 hook 微信后通过广播发来），
 * M12 的令牌及已核对账号使用 Android Keystore 加密，原有模块令牌保留独立存储。
 */
class ElecTokenStore(context: Context) {
    private var generation = 0L

    private val prefs = context.applicationContext
        .getSharedPreferences("sdjupocket_elec", Context.MODE_PRIVATE)

    init {
        // 清理开发版本曾写入的明文 M12 凭据；旧 M9 令牌没有此标记。
        if (prefs.contains(KEY_AUTHORIZED_ACCOUNT)) {
            prefs.edit().remove(KEY_AUTHORIZED_ACCOUNT).remove(KEY_TOKEN).remove(KEY_EXPIRES_AT).apply()
        }
    }

    enum class TokenStatus { MISSING, EXPIRED, VALID }

    private data class StoredToken(val token: String, val expiresAt: Long, val account: String = "")

    val token: String
        @Synchronized get() = currentToken()?.token.orEmpty()

    /** 过期时间（epoch millis） */
    val expiresAt: Long
        @Synchronized get() = currentToken()?.expiresAt ?: 0L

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

    /** 最近一次后台自动续期完成的时间（epoch millis），用于诊断与去抖。 */
    val lastRuntimeRenewAt: Long
        get() = prefs.getLong(KEY_RUNTIME_RENEWED_AT, 0L)

    @Synchronized
    internal fun markRuntimeRenewed(expectedGeneration: Long) {
        if (generation == expectedGeneration) {
            prefs.edit().putLong(KEY_RUNTIME_RENEWED_AT, System.currentTimeMillis()).apply()
        }
    }

    /** 根据房间号推导的流水 ssdm（如 22#214），查询成功后缓存 */
    var lastSsdm: String
        get() = prefs.getString(KEY_LAST_SSDM, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_LAST_SSDM, value).apply()

    @Synchronized
    fun generation(): Long = generation

    @Synchronized
    fun saveToken(value: String, expiresAtMillis: Long, expectedGeneration: Long = generation): Boolean {
        if (generation != expectedGeneration) return false
        prefs.edit()
            .putString(KEY_TOKEN, value)
            .putLong(KEY_EXPIRES_AT, expiresAtMillis)
            .putString(KEY_LAST_ERROR, "")
            .apply()
        return true
    }

    /** Payment calls may use only the account-bound mini program login, never the legacy module. */
    @Synchronized
    internal fun authorizedToken(owner: String): String? = readAuthorizedToken()?.takeIf {
        owner.isNotBlank() && it.account == owner && it.expiresAt > System.currentTimeMillis()
    }?.token

    @Synchronized
    internal fun authorizedExpiresAt(owner: String): Long? =
        readAuthorizedToken()?.takeIf { owner.isNotBlank() && it.account == owner }?.expiresAt

    val authorizedAccount: String
        @Synchronized get() = readAuthorizedToken()?.account.orEmpty()

    @Synchronized
    fun saveAuthorizedToken(value: String, expiresAtMillis: Long, account: String, expectedGeneration: Long): Boolean {
        if (generation != expectedGeneration || account.isBlank() || value.isBlank()) return false
        return runCatching {
            val plaintext = JSONObject().put("token", value).put("account", account)
                .put("expiresAt", expiresAtMillis).toString()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val blob = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
                Base64.encodeToString(cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
            val editor = prefs.edit().putString(KEY_AUTHORIZED_BLOB, blob)
                .remove(KEY_AUTHORIZED_ACCOUNT).putString(KEY_LAST_ERROR, "")
            editor.apply()
            true
        }.getOrDefault(false)
    }

    @Synchronized
    fun tokenStatus(now: Long = System.currentTimeMillis()): TokenStatus {
        val value = currentToken(now) ?: return TokenStatus.MISSING
        if (value.expiresAt <= now) return TokenStatus.EXPIRED
        return TokenStatus.VALID
    }

    /** 模块心跳 5 分钟内有效 */
    fun isModuleActive(now: Long = System.currentTimeMillis()): Boolean {
        val seen = lastModuleSeenAt
        return seen > 0L && now - seen <= MODULE_ACTIVE_WINDOW_MILLIS
    }

    @Synchronized
    fun clearAuthorizedToken() {
        generation++
        prefs.edit().remove(KEY_AUTHORIZED_BLOB).remove(KEY_AUTHORIZED_ACCOUNT).remove(KEY_RUNTIME_RENEWED_AT).apply()
    }

    @Synchronized
    fun clear() {
        generation++
        prefs.edit().clear().apply()
    }

    private fun currentToken(now: Long = System.currentTimeMillis()): StoredToken? {
        val authorized = readAuthorizedToken()
        val legacy = prefs.getString(KEY_TOKEN, "").orEmpty().takeIf { it.isNotEmpty() }
            ?.let { StoredToken(it, prefs.getLong(KEY_EXPIRES_AT, 0L)) }
        return when {
            authorized != null && authorized.expiresAt > now -> authorized
            legacy != null && legacy.expiresAt > now -> legacy
            authorized != null -> authorized
            else -> legacy
        }
    }

    private fun readAuthorizedToken(): StoredToken? {
        val blob = prefs.getString(KEY_AUTHORIZED_BLOB, "").orEmpty()
        if (blob.isEmpty()) return null
        return runCatching {
            val parts = blob.split(':')
            require(parts.size == 2)
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            val plaintext = cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP))
            val json = JSONObject(String(plaintext, Charsets.UTF_8))
            val token = json.getString("token")
            val account = json.getString("account")
            require(token.isNotBlank() && account.isNotBlank())
            StoredToken(token, json.getLong("expiresAt"), account)
        }.getOrElse {
            prefs.edit().remove(KEY_AUTHORIZED_BLOB).apply()
            null
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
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
        private const val KEY_RUNTIME_RENEWED_AT = "runtime_renewed_at"
        private const val KEY_AUTHORIZED_ACCOUNT = "runtime_authorized_account"
        private const val KEY_AUTHORIZED_BLOB = "runtime_authorized_blob"
        private const val KEY_ALIAS = "sdjupocket_electricity_key"
    }
}
