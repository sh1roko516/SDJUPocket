package com.sh1roko.sdjupocket.data.remote.elec

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.data.session.DebugTrace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.sh1roko.sdjupocket.data.session.launchFor
import com.sh1roko.sdjupocket.modules.Builtin
import okhttp3.OkHttpClient

/**
 * 模块 -> App 的可靠推送通道（M9b）。
 *
 * 广播在 App 进程被回收时可能不投递（Android 14 cached-app broadcast deferral / 厂商后台限制），
 * ContentProvider#call 会按需拉起 App 进程，因此模块在发广播的同时（或失败后）调用：
 *
 *   Bundle b = new Bundle();
 *   b.putString("payload", "{\"code\":\"..\",\"token\":\"..\",\"ts\":..}");
 *   b.putString("sig", hmac(canonical));
 *   getContentResolver().call(Uri.parse("content://com.sh1roko.sdjupocket.elec"), "push", null, b);
 *
 * 校验逻辑与广播共用 [ElecCredentialVerifier]（HMAC + ts 窗口 + 防重放）。
 */
class ElecCredentialProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val result = Bundle()
        if (method != METHOD_PUSH) {
            result.putBoolean(KEY_ACCEPTED, false)
            result.putString(KEY_MESSAGE, "unknown method: " + method)
            return result
        }
        val appContext = context?.applicationContext
        if (appContext == null) {
            result.putBoolean(KEY_ACCEPTED, false)
            result.putString(KEY_MESSAGE, "no context")
            return result
        }
        val credential = ElecCredentialVerifier.parsePayload(
            extras?.getString(EXTRA_PAYLOAD),
            extras?.getString(EXTRA_SIG),
        ) ?: flatCredential(extras)
        if (credential == null) {
            result.putBoolean(KEY_ACCEPTED, false)
            result.putString(KEY_MESSAGE, "empty payload")
            return result
        }
        // Provider 可能早于 Application.onCreate，通过同一实例协调清除与在途请求。
        ServiceLocator.init(appContext)
        val modules = ServiceLocator.modules
        val admission = modules.admission(Builtin.Electricity) ?: run {
            result.putBoolean(KEY_ACCEPTED, false)
            result.putString(KEY_MESSAGE, "disabled")
            return result
        }
        val store = ServiceLocator.elecTokenStore
        val generation = store.generation()
        scope.launchFor(modules, Builtin.Electricity) {
            val error = ElecCredentialVerifier.handle(store, credential, generation, admission) { code ->
                runCatching { ElecWxClient(sharedHttp).exchangeCode(code) }
            }
            if (error.isNotEmpty()) DebugTrace.log("ELEC provider rejected")
        }
        result.putBoolean(KEY_ACCEPTED, true)
        return result
    }

    private fun flatCredential(extras: Bundle?): ElecCredentialVerifier.Credential? {
        if (extras == null) return null
        val token = extras.getString(EXTRA_TOKEN).orEmpty()
        val code = extras.getString(EXTRA_CODE).orEmpty()
        val ts = extras.getLong(EXTRA_TS, 0L).takeIf { it > 0L }
            ?: extras.getString(EXTRA_TS)?.toLongOrNull()
            ?: 0L
        if (token.isEmpty() && code.isEmpty() && ts <= 0L) return null
        return ElecCredentialVerifier.Credential(
            token = token,
            code = code,
            ts = ts,
            expiresAt = extras.getLong(EXTRA_EXPIRES_AT, 0L),
            signature = extras.getString(EXTRA_SIG).orEmpty(),
        )
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    companion object {
        const val AUTHORITY = "com.sh1roko.sdjupocket.elec"
        const val METHOD_PUSH = "push"
        const val KEY_ACCEPTED = "accepted"
        const val KEY_MESSAGE = "message"
        const val EXTRA_PAYLOAD = "payload"
        const val EXTRA_SIG = "sig"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_CODE = "code"
        const val EXTRA_TS = "ts"
        const val EXTRA_EXPIRES_AT = "expiresAt"

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** 只用于换 token 的短请求，不需要 cookie */
        private val sharedHttp by lazy { OkHttpClient() }
    }
}
