package com.sh1roko.sdjupocket.data.local

import android.content.Context
import com.sh1roko.sdjupocket.core.storage.DeviceCipher
import android.util.Log
import androidx.core.content.edit

/**
 * 账号密码加密存储（M7）。
 *
 * 方案：Android Keystore 里生成 AES-256/GCM 密钥（密钥不出安全硬件/系统密钥库），
 * 明文 = 学号 + NUL + 密码，加密后把 IV 和密文 Base64 拼起来存 SharedPreferences。
 * - 首次登录成功后写入；
 * - 退出登录立即删除；
 * - 密钥被系统作废（例如锁屏凭据重置）时解密失败，自动清空并当作无凭据处理。
 *
 * 用途：会话过期时静默续期（不需要用户重新输入）。
 */
class CredentialStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("sdjupocket_credentials", Context.MODE_PRIVATE)

    @Synchronized
    fun save(username: String, password: String) {
        runCatching {
            val blob = encryption.seal(username + SEPARATOR + password)
            prefs.edit { putString(KEY_BLOB, blob) }
            Log.i(TAG, "credentials saved (keystore encrypted)")
        }.onFailure { error ->
            clear()
            Log.w(TAG, "save failed: " + error.javaClass.simpleName)
        }
    }

    /** 解密取回学号+密码；没有/解密失败返回 null */
    @Synchronized
    fun load(): Pair<String, String>? {
        val blob = prefs.getString(KEY_BLOB, "").orEmpty()
        if (blob.isEmpty()) return null
        return runCatching {
            val plain = encryption.open(blob)
            val index = plain.indexOf(SEPARATOR)
            require(index > 0) { "bad plain" }
            plain.substring(0, index) to plain.substring(index + 1)
        }.onFailure { error ->
            Log.w(TAG, "load failed, dropping stored credentials: " + error.javaClass.simpleName)
            clear()
        }.getOrNull()
    }

    fun has(): Boolean = prefs.getString(KEY_BLOB, "").orEmpty().isNotEmpty()

    @Synchronized
    fun clear() {
        prefs.edit { remove(KEY_BLOB) }
    }

    private val encryption = DeviceCipher("sdjupocket_credentials_key")

    private companion object {
        const val TAG = "CredentialStore"
        const val SEPARATOR = '\u0000'
        const val KEY_BLOB = "blob"
    }
}
