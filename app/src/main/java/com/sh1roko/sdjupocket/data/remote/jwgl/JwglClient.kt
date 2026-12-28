package com.sh1roko.sdjupocket.data.remote.jwgl

import com.sh1roko.sdjupocket.data.model.SchedulePayload
import com.sh1roko.sdjupocket.core.network.consumeCancellable
import com.sh1roko.sdjupocket.data.model.JwglException
import com.sh1roko.sdjupocket.data.model.ScheduleAuthExpiredException
import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.time.YearMonth

/**
 * 教务 EAMS（jwgl）客户端。
 *
 * 1) CAS 登录，service = eams-door jwt cas login（带 redirect_uri）；
 * 2) GET 该 service + ticket，**不跟随 302**，从 Location 里取 idToken=<JWT>；
 * 3) API 请求带 X-Id-Token / X-FORWARD-ID-TOKEN / Authorization: "JWTToken  " + token。
 *
 * 契约见 task-4 / docs/API-NOTES.md 第 3 节。
 */
class JwglClient(
    private val casClient: CasClient,
    /** 不跟随重定向的 client（用来抓 302 Location） */
    private val noRedirectHttp: OkHttpClient,
) {

    /** 用学号密码换 idToken（JWT，TTL 约 8.3h，exp 在 payload 里） */
    @Throws(JwglException::class)
    suspend fun fetchIdToken(username: String, password: String): String {
        val ticket = casClient.loginCancellable(username, password, CAS_SERVICE).ticket
        val url = CAS_SERVICE + "&ticket=" + URLEncoder.encode(ticket, "UTF-8")
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        return noRedirectHttp.newCall(request).consumeCancellable { response ->
            val location = response.header("Location")
                ?: throw JwglException("教务未返回 idToken（HTTP " + response.code + "）")
            val match = ID_TOKEN_REGEX.find(location)
                ?: throw JwglException("教务 idToken 解析失败")
            val token = match.groupValues[1]
            if (token.isBlank()) throw JwglException("教务 idToken 为空")
            token
        }
    }

    /** 拉取整学期课表原始 JSON（按学期内的代表月份查询） */
    @Throws(JwglException::class)
    suspend fun fetchSchedulesRaw(idToken: String, month: YearMonth): String {
        val url = SCHEDULE_URL + "?date=" + month
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("X-Id-Token", idToken)
            .header("X-FORWARD-ID-TOKEN", idToken)
            .header(AUTHORIZATION, AUTH_SCHEME_PREFIX + idToken)
            .header("Accept", "application/json")
            .get()
            .build()
        return noRedirectHttp.newCall(request).consumeCancellable { response ->
            if (response.code == 401 || response.code == 403 || response.isRedirect) {
                throw ScheduleAuthExpiredException("教务登录态已失效")
            }
            if (!response.isSuccessful) {
                throw JwglException("课表接口失败（HTTP " + response.code + "）")
            }
            val body = response.body ?: throw JwglException("课表接口返回空响应")
            val limit = SchedulePayload.MAX_BYTES.toLong()
            // Bound decoded bytes too: content length is absent on chunked and gzip responses.
            if (body.contentLength() > limit || body.source().request(limit + 1)) {
                throw JwglException("课表数据超过 1 MiB，已保留原课表")
            }
            body.string().ifBlank { throw JwglException("课表接口返回空响应") }
        }
    }

    /** 从 JWT 的 exp 字段取过期时间（毫秒）；解析失败时按 7h 兜底 */
    fun expiresAtMillis(idToken: String): Long {
        val parts = idToken.split(".")
        if (parts.size >= 2) {
            val payload = runCatching {
                val decoded = android.util.Base64.decode(parts[1], android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)
                String(decoded, Charsets.UTF_8)
            }.getOrNull()
            if (!payload.isNullOrBlank()) {
                val exp = runCatching { org.json.JSONObject(payload).optLong("exp", 0L) }.getOrDefault(0L)
                if (exp > 0L) return exp * 1000L
            }
        }
        return System.currentTimeMillis() + DEFAULT_TTL_MILLIS
    }

    companion object {
        const val CAS_SERVICE =
            "https://jwgl.sdju.edu.cn/eams-door/jwt/cas/login?redirect_uri=https://jwgl.sdju.edu.cn/uniapp/index.html"
        private const val API_BASE = "https://jwgl.sdju.edu.cn/eams-door"
        private const val SCHEDULE_URL = API_BASE + "/api/v1/protal-schedule/getSchedules"

        /** 注意：JWTToken 后面是**两个空格** */
        private const val AUTHORIZATION = "Authorization"
        private const val AUTH_SCHEME_PREFIX = "JWTToken  "
        private const val DEFAULT_TTL_MILLIS = 7L * 60L * 60L * 1000L
        private val ID_TOKEN_REGEX = Regex("idToken=([^&]+)")
    }
}
