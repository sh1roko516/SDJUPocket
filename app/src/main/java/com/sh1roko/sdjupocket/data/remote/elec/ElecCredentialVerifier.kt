package com.sh1roko.sdjupocket.data.remote.elec

import kotlinx.coroutines.ensureActive
import android.util.Log
import com.sh1roko.sdjupocket.data.local.ElecTokenStore
import com.sh1roko.sdjupocket.data.session.DebugTrace
import org.json.JSONObject
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 模块广播/Provider 的共校验逻辑（M9b）。
 *
 * 校验顺序：内容非空 -> ts 10 分钟窗口 -> ts 严格递增（防重放）-> HMAC-SHA256 验签。
 * 通过后：心跳只更新时间；token 落库（优先 JWT exp）；code 立即换 JWT。
 */
object ElecCredentialVerifier {

    const val SECRET = "SDJU_POCKET_ELEC_V1"
    private const val TAG = "ElecReceiver"
    private const val MAX_TS_SKEW_MILLIS = 10L * 60L * 1000L
    private const val DEFAULT_TTL_MILLIS = 2L * 60L * 60L * 1000L

    data class Credential(
        val token: String,
        val code: String,
        val ts: Long,
        val expiresAt: Long,
        val signature: String,
    )

    fun parsePayload(payloadText: String?, signature: String?): Credential? {
        if (payloadText.isNullOrEmpty()) return null
        // 兼容 "b64:<base64(JSON)>"（adb/content 等传输通道对引号不友好时使用；模块直接发 JSON 即可）
        val text = if (payloadText.startsWith("b64:")) {
            runCatching {
                String(android.util.Base64.decode(payloadText.removePrefix("b64:"), android.util.Base64.NO_WRAP), Charsets.UTF_8)
            }.getOrNull() ?: return null
        } else {
            payloadText
        }
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return null
        return Credential(
            token = json.optString("token"),
            code = json.optString("code"),
            ts = json.optLong("ts", 0L),
            expiresAt = json.optLong("expiresAt", 0L),
            signature = signature.orEmpty(),
        )
    }

    /** 处理一条凭据/心跳；返回空串表示成功，否则是错误描述 */
    internal suspend fun handle(
        store: ElecTokenStore,
        credential: Credential,
        generation: Long,
        admission: com.sh1roko.sdjupocket.modules.ModuleStore.Admission,
        exchange: suspend (String) -> Result<ElecAuthToken>,
    ): String {
        val earlyResult = admission.commit {
            if (generation != store.generation()) return@commit "stale"
            if (credential.token.isEmpty() && credential.code.isEmpty() && credential.ts <= 0L) {
                store.lastError = "广播内容为空"
                DebugTrace.log("ELEC broadcast empty payload")
                return@commit "empty"
            }
            val now = System.currentTimeMillis()
            if (kotlin.math.abs(now - credential.ts) > MAX_TS_SKEW_MILLIS) {
                store.lastError = "广播已过期（时间戳偏差过大）"
                DebugTrace.log("ELEC broadcast stale ts=" + credential.ts)
                return@commit "stale"
            }
            val lastTs = store.lastBroadcastTs
            if (credential.ts < lastTs) {
                store.lastError = "广播时间戳过旧（可能被重放）"
                DebugTrace.log("ELEC broadcast stale/replay ts=" + credential.ts + " last=" + lastTs)
                return@commit "replay"
            }
            if (credential.ts == lastTs) {
                // 同一 ts：只有完全相同的签名才视为「双通道重复投递」，幂等忽略
                if (credential.signature.equals(store.lastBroadcastSig, ignoreCase = true)) {
                    DebugTrace.log("ELEC duplicate delivery ignored ts=" + credential.ts)
                    return@commit ""
                }
                store.lastError = "广播时间戳重复（可能被重放）"
                DebugTrace.log("ELEC broadcast replay ts=" + credential.ts + " last=" + lastTs)
                return@commit "replay"
            }
            if (!verifySignature(credential)) {
                store.lastError = "签名校验失败（模块与 App 的签名格式不一致）"
                DebugTrace.log("ELEC broadcast bad signature")
                return@commit "bad-signature"
            }
            store.lastBroadcastTs = credential.ts
            store.lastBroadcastSig = credential.signature
            store.lastModuleSeenAt = now

            if (credential.token.isNotEmpty()) {
                val jwtExpire = jwtExpiresAt(credential.token)
                val expire = when {
                    jwtExpire > 0L -> jwtExpire
                    credential.expiresAt > 0L -> credential.expiresAt
                    else -> now + DEFAULT_TTL_MILLIS
                }
                if (!store.saveToken(credential.token, expire, generation)) return@commit "stale"
                DebugTrace.log("ELEC token received expiresAt=" + expire)
                ElecCredentialBus.notifyUpdated()
                return@commit ""
            }
            null
        }
        if (earlyResult != null) return earlyResult
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (credential.code.isEmpty()) return admission.commit {
            ElecCredentialBus.notifyUpdated()
            ""
        }
        val result = exchange(credential.code)
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        return admission.commit {
            if (generation != store.generation()) return@commit "stale"
            val auth = result.getOrNull()
            if (auth == null) {
                store.lastError = "换取令牌失败，请重试"
                return@commit "exchange"
            }
            if (!store.saveToken(auth.token, auth.expiresAtMillis, generation)) return@commit "stale"
            ElecCredentialBus.notifyUpdated()
            ""
        }
    }

    /** 兼容多种 canonical 形式（模块约定第一种；其余为过渡期兜底） */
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
            java.security.MessageDigest.isEqual(
                hmacHex(canonical).toByteArray(Charsets.UTF_8),
                sig.toByteArray(Charsets.UTF_8),
            )
        }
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
}
