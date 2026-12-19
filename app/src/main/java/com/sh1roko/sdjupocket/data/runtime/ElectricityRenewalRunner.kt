package com.sh1roko.sdjupocket.data.runtime

import android.content.Context
import android.util.Log
import com.sh1roko.sdjupocket.data.local.ElecTokenStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.remote.elec.ElecWxClient
import github.ryf5584.wxruntime.core.RustCore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.withLock
import okhttp3.OkHttpClient
import org.json.JSONObject

/**
 * One background renewal pass, running inside the spoofed runtime process.
 *
 * Mirrors WeAppDev's own SessionRenewJobService: restore the runtime, call its Rust session
 * sweep, and — when the electricity token is missing or about to expire — request a fresh
 * mini-program login code, exchange it for a token and store it. The code is only stored when
 * the runtime account still matches the token owner, so an account switch or logout wins the
 * race.
 */
internal object ElectricityRenewalRunner {
    private const val TAG = "ElecRenew"

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun run(context: Context, stopped: () -> Boolean) {
        val app = context.applicationContext
        val session = SessionStore(app)
        val tokens = ElecTokenStore(app)
        val account = tokens.authorizedAccount
        val apk = ElectricityRuntimeBootstrap.activeApk(app)
        if (!RenewalPolicy.eligible(session.isLoggedIn, apk != null, account, session.loginName)) {
            Log.i(
                TAG,
                "stage=skip reason=" + when {
                    !session.isLoggedIn -> "logged-out"
                    apk == null -> "no-runtime"
                    else -> "account-mismatch"
                },
            )
            return
        }
        val runtimeApk = requireNotNull(apk)
        val directory = try {
            ElectricityRuntimeBootstrap.initialize(app, runtimeApk)
        } catch (error: Throwable) {
            Log.w(TAG, "stage=initialize-failed " + error.javaClass.simpleName)
            return
        }
        if (stopped()) return
        val now = System.currentTimeMillis()
        val refreshToken = RenewalPolicy.needsTokenRefresh(tokens.tokenStatus(now), tokens.expiresAt, now)
        var codeJson: String? = null
        ElectricityRuntimeBootstrap.coreLock.withLock {
            val renewed = runCatching { ElectricityRuntimeBootstrap.renewSession(directory) }
                .onFailure { Log.w(TAG, "stage=session-renew-failed " + it.javaClass.simpleName) }
                .getOrDefault(false)
            if (!renewed || stopped()) return
            if (refreshToken) {
                codeJson = runCatching {
                    RustCore.o1iOl0i1OlO0l1iOoi10Ool1(JSONObject().put("appid", RuntimeService.APPID).toString())
                }.onFailure {
                    Log.w(TAG, "stage=code-request-failed " + it.javaClass.simpleName)
                }.getOrNull()
            }
        }
        if (stopped()) return
        tokens.lastRuntimeRenewAt = System.currentTimeMillis()
        if (!refreshToken) {
            Log.i(TAG, "stage=session-renewed token=valid")
            return
        }
        val code = parseLoginCode(codeJson)
        if (code == null) {
            Log.i(TAG, "stage=token-renew-skipped reason=no-code")
            return
        }
        exchangeToken(session, tokens, account, code, stopped)
    }

    private fun parseLoginCode(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val json = JSONObject(raw)
            if (json.optInt("ret", Int.MIN_VALUE) != 0) return null
            json.optString("code").takeIf { it.isNotBlank() && it != "null" }
        }.getOrNull()
    }

    private fun exchangeToken(session: SessionStore, tokens: ElecTokenStore, account: String, code: String, stopped: () -> Boolean) {
        try {
            val generation = tokens.generation()
            val client = ElecWxClient(httpClient)
            val auth = client.exchangeCode(code)
            if (session.loginName != account || tokens.authorizedAccount != account) return
            if (client.accountStudentNo(auth.token) != account) {
                Log.i(TAG, "stage=token-renew-skipped reason=account-mismatch")
                return
            }
            if (stopped() || session.loginName != account || tokens.authorizedAccount != account) return
            val saved = tokens.saveAuthorizedToken(auth.token, auth.expiresAtMillis, account, generation)
            Log.i(TAG, "stage=token-renewed saved=" + saved)
        } catch (error: Throwable) {
            Log.w(TAG, "stage=token-renew-failed " + error.javaClass.simpleName)
        }
    }
}
