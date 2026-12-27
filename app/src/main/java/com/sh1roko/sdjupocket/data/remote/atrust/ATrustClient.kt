package com.sh1roko.sdjupocket.data.remote.atrust

import android.util.Base64
import com.sh1roko.sdjupocket.data.model.AtrustException
import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLDecoder
import java.security.SecureRandom

/**
 * SDJU aTrust 2.0（Sangfor 零信任网关）客户端。
 *
 * 移植自 tools/recon/atrust/atrust_client.py：
 *  1) authConfig 拿 csrfToken
 *  2) CAS 登录（service = atrust 的 /passport/v1/auth/cas?sfDomain=cas，**带 :443**）
 *  3) GET CAS 回调（不跟随 302）→ Location 里 data=<urlencoded JSON> → data.ticket
 *  4) POST /controller/v1/public/reportEnv 绑定设备
 *  5) GET /passport/v1/auth/authCheck → nextService 为空即登录完成
 *
 * 注意：所有 passport/controller 接口都必须带
 *  clientType=SDPBrowserClient&platform=Windows&lang=zh-CN
 * 以及 x-csrf-token / x-sdp-traceid(8hex) / x-sdp-rid(Base64 host)，缺一个就是 400 空页。
 */
class ATrustClient(
    /** 共享 OkHttp（按域名持久化 Cookie） */
    private val http: OkHttpClient,
    /** 同 CookieJar 但不跟随重定向（抓 CAS 回调 Location） */
    private val noRedirectHttp: OkHttpClient,
    private val casClient: CasClient,
) {

    @Volatile
    private var csrf: String = ""

    @Volatile
    var nextService: String = ""

    @Volatile
    var onlineInfo: String = ""

    private val deviceId: String by lazy {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        "00" + bytes.joinToString("") { String.format("%02x", it) }
    }

    /** 完整登录链（会跑 3 次网络往返 + CAS 登录），阻塞，需在 IO 线程调用 */
    @Throws(AtrustException::class)
    suspend fun login(username: String, password: String) = withContext(Dispatchers.IO) {
        fetchAuthConfig()
        val ticket = casClient.login(username, password, CAS_CALLBACK).ticket
        // CAS_CALLBACK 自带 ?sfDomain=cas，这里用 HttpUrl 追加参数避免出现第二个 "?"
        val callbackUrl = CAS_CALLBACK.toHttpUrl().newBuilder()
            .addQueryParameter("ticket", ticket)
            .build()
            .toString()
        val location = callGet(callbackUrl, followRedirect = false).use { response ->
            response.header("Location")
                ?: throw AtrustException("aTrust CAS 回调无 Location（HTTP " + response.code + "）")
        }
        val sidTicket = extractDataTicket(location)
            ?: throw AtrustException("aTrust CAS 回调 data.ticket 解析失败")
        reportEnv(sidTicket)
        authCheck()
    }

    private fun fetchAuthConfig() {
        val url = ATRUST_BASE + "/passport/v1/public/authConfig?" + CLIENT_QUERY + "&mod=1"
        val json = callGet(url, followRedirect = true).use { response ->
            val body = response.body?.string().orEmpty()
            runCatching { JSONObject(body) }.getOrNull()
                ?: throw AtrustException("authConfig 返回非 JSON（HTTP " + response.code + "）")
        }
        val data = json.optJSONObject("data") ?: JSONObject()
        val security = data.optJSONObject("security") ?: JSONObject()
        csrf = security.optString("csrfToken").ifEmpty { csrf }
        if (csrf.isEmpty()) throw AtrustException("authConfig 未返回 csrfToken")
    }

    private fun reportEnv(sidTicket: String) {
        val payload = JSONObject().apply {
            put("ticket", sidTicket)
            put("deviceId", deviceId)
            put(
                "env",
                JSONObject().put(
                    "endpoint",
                    JSONObject().put("device_id", deviceId)
                        .put("device", JSONObject().put("type", "browser")),
                ),
            )
        }
        val request = Request.Builder()
            .url(ATRUST_BASE + "/controller/v1/public/reportEnv?" + CLIENT_QUERY)
            .headers(baseHeaders().apply {
                set("Content-Type", "application/json")
                set("x-csrf-token", csrf)
            }.build())
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw AtrustException("reportEnv 失败（HTTP " + response.code + "）")
            }
        }
    }

    private fun authCheck() {
        val request = Request.Builder()
            .url(ATRUST_BASE + "/passport/v1/auth/authCheck?" + CLIENT_QUERY)
            .headers(baseHeaders().apply { set("x-csrf-token", csrf) }.build())
            .get()
            .build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            val json = runCatching { JSONObject(body) }.getOrNull()
                ?: throw AtrustException("authCheck 返回非 JSON（HTTP " + response.code + "）")
            if (json.optInt("code", -1) != 0) {
                throw AtrustException("authCheck 失败：" + body.take(160))
            }
            val data = json.optJSONObject("data") ?: JSONObject()
            nextService = data.optString("nextService")
            onlineInfo = data.optJSONObject("onlineInfo")?.toString().orEmpty()
            if (nextService.isNotEmpty()) {
                throw AtrustException("aTrust 要求二次认证（nextService=" + nextService + "）")
            }
        }
    }

    private fun callGet(url: String, followRedirect: Boolean): okhttp3.Response {
        val client = if (followRedirect) http else noRedirectHttp
        val request = Request.Builder()
            .url(url)
            .headers(baseHeaders().build())
            .get()
            .build()
        return client.newCall(request).execute()
    }

    private fun baseHeaders(): okhttp3.Headers.Builder = okhttp3.Headers.Builder().apply {
        set("User-Agent", USER_AGENT)
        set("Accept", "application/json, text/plain, */*")
        set("Referer", ATRUST_BASE + "/portal/shortcut.html")
        set("x-sdp-rid", Base64.encodeToString(ATRUST_HOST.toByteArray(), Base64.NO_WRAP))
        set("x-sdp-traceid", randomTraceId())
    }

    private fun randomTraceId(): String {
        val bytes = ByteArray(4)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { String.format("%02x", it) }
    }

    private fun extractDataTicket(location: String): String? {
        val query = runCatching { java.net.URI(location).rawQuery }.getOrNull() ?: return null
        query.split("&").forEach { pair ->
            val idx = pair.indexOf('=')
            if (idx > 0 && pair.substring(0, idx) == "data") {
                val decoded = runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrNull()
                    ?: return null
                val json = runCatching { JSONObject(decoded) }.getOrNull() ?: return null
                return json.optString("ticket").takeIf { it.isNotEmpty() }
            }
        }
        return null
    }

    companion object {
        const val ATRUST_BASE = "https://atrust.sdju.edu.cn"
        private const val ATRUST_HOST = "atrust.sdju.edu.cn"

        /** CAS service（注意 aTrust 这里**带 :443**，epay 的不能带） */
        const val CAS_CALLBACK = "https://atrust.sdju.edu.cn:443/passport/v1/auth/cas?sfDomain=cas"
        const val CLIENT_QUERY = "clientType=SDPBrowserClient&platform=Windows&lang=zh-CN"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
