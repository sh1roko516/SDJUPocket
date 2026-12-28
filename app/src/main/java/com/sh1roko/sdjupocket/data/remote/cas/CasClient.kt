package com.sh1roko.sdjupocket.data.remote.cas

import com.sh1roko.sdjupocket.core.network.consumeCancellable
import com.sh1roko.sdjupocket.data.model.CasException
import com.sh1roko.sdjupocket.data.model.CasTicket
import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject

/**
 * SDJU 统一认证 (lyuapServer) 客户端。
 * 契约见 docs/API-NOTES.md 第 1 节。
 */
class CasClient(private val http: OkHttpClient) {

    /** 表单登录，成功返回 TGT + ticket（ticket 已绑定 service） */
    @Throws(CasException::class)
    fun login(username: String, password: String, service: String): CasTicket =
        http.newCall(loginRequest(username, password, service)).execute().use(::ticket)

    internal suspend fun loginCancellable(username: String, password: String, service: String): CasTicket =
        http.newCall(loginRequest(username, password, service)).consumeCancellable(::ticket)

    private fun loginRequest(username: String, password: String, service: String): Request {
        val loginUserToken = JsbnRsa.encrypt(REPLAY_TAG + System.currentTimeMillis().toString())
        val form = FormBody.Builder()
            .add("username", username)
            .add("password", JsbnRsa.encrypt(password))
            .add("service", service)
            .add("loginType", "0")
            .add("id", "")
            .add("code", "")
            .add("otpcode", "")
            .build()

        return Request.Builder()
            .url(TICKETS_URL)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json, text/plain, */*")
            .header("Origin", AUTH_BASE)
            .header("Referer", "$AUTH_BASE/lyuapServer/login")
            .header("loginUserToken", loginUserToken)
            .header("loginToken", "loginToken")
            .post(form)
            .build()
    }

    private fun ticket(response: Response): CasTicket {
        val body = response.body?.string().orEmpty()
        if (body.isBlank()) throw CasException("CAS 返回空响应（HTTP " + response.code + "）")

        val json = runCatching { JSONObject(body) }.getOrElse {
            throw CasException("无法识别统一认证的响应，请稍后重试")
        }
        val tgt = json.optString("tgt")
        val ticket = json.optString("ticket")
        if (tgt.isNotEmpty() && ticket.isNotEmpty()) {
            return CasTicket(tgt = tgt, ticket = ticket)
        }
        // 失败：{"data":{"code":"PASSERROR","data":"3"}}
        val data = json.optJSONObject("data")
        throw CasException(casFailureMessage(data))
    }

    private companion object {
        const val AUTH_BASE = "https://authserver.sdju.edu.cn"
        const val TICKETS_URL = "$AUTH_BASE/lyuapServer/v1/tickets"
        const val REPLAY_TAG = "lyasp"
    }
}

/** Never pass through a service response, a ticket or an arbitrary error field to the login screen. */
internal fun casFailureMessage(data: JSONObject?): String = when (data?.optString("code")) {
    "PASSERROR" -> {
        val failures = data.optString("data").toIntOrNull()?.takeIf { it > 0 }
        "学号或密码错误" + (failures?.let { "（已失败 $it 次）" } ?: "")
    }
    "NOUSER" -> "请检查学号是否正确"
    "CAPTCHAERROR" -> "验证码错误（暂不支持，请稍后重试）"
    else -> "统一认证未通过，请稍后重试"
}
