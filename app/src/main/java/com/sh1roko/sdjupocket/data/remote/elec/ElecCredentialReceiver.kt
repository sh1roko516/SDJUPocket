package com.sh1roko.sdjupocket.data.remote.elec

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.sh1roko.sdjupocket.BuildConfig
import com.sh1roko.sdjupocket.data.session.DebugTrace
import com.sh1roko.sdjupocket.di.ServiceLocator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 接收 LSPosed 模块从微信 appbrand 进程发来的电费凭据（M9b）。
 *
 * 安全约束（模块侧必须一致，见 docs/API-NOTES-elec.md）：
 * - 显式广播（setPackage 到本 App），action 见 [ACTION_CREDENTIAL] / [ACTION_MODULE_READY]；
 * - extras：payload JSON {"token","code","ts"} 或扁平 token/code/ts，外加 sig；
 * - sig = HMAC-SHA256(key, "code=<code>&token=<token>&ts=<ts>") 的小写 hex；
 * - ts 为毫秒，校验 10 分钟窗口 + 每 action 严格递增（防重放）。
 *
 * 收到 code 时立即换 JWT 并落库（ElecTokenStore），随后通知 UI 刷新。
 */
class ElecCredentialReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != ACTION_CREDENTIAL && action != ACTION_MODULE_READY) return
        val pending = goAsync()
        val appContext = context.applicationContext
        scope.launch {
            try {
                handle(appContext, action, intent)
            } catch (error: Throwable) {
                Log.w(TAG, "handle failed: " + error.javaClass.simpleName + " " + error.message)
                DebugTrace.log("ELEC broadcast error: " + error.message)
            } finally {
                runCatching { pending.finish() }
            }
        }
    }

    private suspend fun handle(context: Context, action: String, intent: Intent) {
        val store = ServiceLocator.elecTokenStore
        val credential = parse(intent)
        if (credential == null) {
            store.lastError = "广播内容为空"
            DebugTrace.log("ELEC broadcast empty payload action=" + action)
            return
        }
        val now = System.currentTimeMillis()
        if (kotlin.math.abs(now - credential.ts) > MAX_TS_SKEW_MILLIS) {
            store.lastError = "广播已过期（时间戳偏差过大）"
            DebugTrace.log("ELEC broadcast stale ts=" + credential.ts)
            return
        }
        if (credential.ts <= store.lastBroadcastTs) {
            store.lastError = "广播时间戳重复（可能被重放）"
            DebugTrace.log("ELEC broadcast replay ts=" + credential.ts + " last=" + store.lastBroadcastTs)
            return
        }
        if (!verifySignature(credential)) {
            store.lastError = "签名校验失败（模块与 App 的签名格式不一致）"
            DebugTrace.log("ELEC broadcast bad signature action=" + action)
            return
        }
        store.lastBroadcastTs = credential.ts
        store.lastModuleSeenAt = now

        if (credential.token.isNotEmpty()) {
            // 模块直接给出了 JWT：优先用 JWT 里的 exp，解析不出再按 2h 兜底
            val jwtExpire = jwtExpiresAt(credential.token)
            val expire = when {
                jwtExpire > 0L -> jwtExpire
                credential.expiresAt > 0L -> credential.expiresAt
                else -> now + DEFAULT_TTL_MILLIS
            }
            store.saveToken(credential.token, expire)
            DebugTrace.log("ELEC token received expiresAt=" + expire)
            ElecCredentialBus.notifyUpdated()
            return
        }
        if (credential.code.isNotEmpty()) {
            val result = runCatching { ServiceLocator.elecWxClient.exchangeCode(credential.code) }
            result.onSuccess { auth ->
                store.saveToken(auth.token, auth.expiresAtMillis)
                DebugTrace.log("ELEC exchanged code -> token expiresAt=" + auth.expiresAtMillis)
                ElecCredentialBus.notifyUpdated()
            }.onFailure { error ->
                store.lastError = "换取令牌失败：" + (error.message ?: error.javaClass.simpleName)
                DebugTrace.log("ELEC exchange failed: " + error.message)
            }
            return
        }
        // module_ready：只更新心跳
        DebugTrace.log("ELEC module heartbeat")
        ElecCredentialBus.notifyUpdated()
    }

    private fun parse(intent: Intent): Credential? {
        val payloadText = intent.getStringExtra(EXTRA_PAYLOAD)
        if (!payloadText.isNullOrEmpty()) {
            val json = runCatching { JSONObject(payloadText) }.getOrNull() ?: return null
            return Credential(
                token = json.optString("token"),
                code = json.optString("code"),
                ts = json.optLong("ts", 0L),
                expiresAt = json.optLong("expiresAt", 0L),
                signature = intent.getStringExtra(EXTRA_SIG).orEmpty(),
            )
        }
        val token = intent.getStringExtra(EXTRA_TOKEN).orEmpty()
        val code = intent.getStringExtra(EXTRA_CODE).orEmpty()
        val ts = intent.getLongExtra(EXTRA_TS, 0L).takeIf { it > 0L }
            ?: intent.getStringExtra(EXTRA_TS)?.toLongOrNull()
            ?: 0L
        return Credential(
            token = token,
            code = code,
            ts = ts,
            expiresAt = intent.getLongExtra(EXTRA_EXPIRES_AT, 0L),
            signature = intent.getStringExtra(EXTRA_SIG).orEmpty(),
        )
    }

    /**
     * 兼容多种 canonical 形式（模块侧约定为第一种；其余是过渡期兜底）：
     * 1) code=..&token=..&ts=..
     * 2) token=..&code=..&ts=..
     * 3) ts=..&code=..&token=..
     * 4) code|token|ts（值直接拼接）
     */
    private fun verifySignature(credential: Credential): Boolean {
        val sig = credential.signature.trim().lowercase()
        if (sig.isEmpty()) return false
        val ts = credential.ts.toString()
        val candidates = listOf(
            "code=" + credential.code + "&token=" + credential.token + "&ts=" + ts,
            "token=" + credential.token + "&code=" + credential.code + "&ts=" + ts,
            "ts=" + ts + "&code=" + credential.code + "&token=" + credential.token,
            credential.code + "|" + credential.token + "|" + ts,
            credential.code + credential.token + ts,
        )
        return candidates.any { canonical ->
            val expected = hmacHex(canonical)
            java.security.MessageDigest.isEqual(
                expected.toByteArray(Charsets.UTF_8),
                sig.toByteArray(Charsets.UTF_8),
            )
        }
    }

    /** 解析 JWT payload 的 exp（秒 -> 毫秒）；不是 JWT 或解析失败返回 0 */
    private fun jwtExpiresAt(token: String): Long {
        val parts = token.split('.')
        if (parts.size < 2) return 0L
        return runCatching {
            val payload = String(
                android.util.Base64.decode(
                    parts[1],
                    android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP,
                ),
                Charsets.UTF_8,
            )
            JSONObject(payload).optLong("exp", 0L) * 1000L
        }.getOrDefault(0L)
    }

    private fun hmacHex(canonical: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(SECRET.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val bytes = mac.doFinal(canonical.toByteArray(Charsets.UTF_8))
        val builder = StringBuilder(bytes.size * 2)
        bytes.forEach { byte ->
            val value = byte.toInt() and 0xFF
            if (value < 0x10) builder.append('0')
            builder.append(Integer.toHexString(value))
        }
        return builder.toString()
    }

    private data class Credential(
        val token: String,
        val code: String,
        val ts: Long,
        val expiresAt: Long,
        val signature: String,
    )

    companion object {
        const val ACTION_CREDENTIAL = "com.sh1roko.sdjupocket.ACTION_ELEC_CREDENTIAL"
        const val ACTION_MODULE_READY = "com.sh1roko.sdjupocket.ACTION_ELEC_MODULE_READY"

        const val EXTRA_PAYLOAD = "payload"
        const val EXTRA_SIG = "sig"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_CODE = "code"
        const val EXTRA_TS = "ts"
        const val EXTRA_EXPIRES_AT = "expiresAt"

        /** 与 LSPosed 模块共用的 HMAC key（仅防其它应用伪造广播，不是服务端密钥） */
        const val SECRET = "SDJU_POCKET_ELEC_V1"

        private const val TAG = "ElecReceiver"
        private const val MAX_TS_SKEW_MILLIS = 10L * 60L * 1000L
        private const val DEFAULT_TTL_MILLIS = 2L * 60L * 60L * 1000L

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
