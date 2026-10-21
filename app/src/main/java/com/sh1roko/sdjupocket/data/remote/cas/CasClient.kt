package com.sh1roko.sdjupocket.data.remote.cas

import com.sh1roko.sdjupocket.data.model.CasException
import com.sh1roko.sdjupocket.data.model.CasTicket
import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * SDJU 统一认证 (lyuapServer) 客户端。
 * 契约见 docs/API-NOTES.md 第 1 节。
 */
class CasClient(private val http: OkHttpClient) {

    /** 表单登录，成功返回 TGT + ticket（ticket 已绑定 service） */
    @Throws(CasException::class)
    fun login(username: String, password: String, service: String): CasTicket {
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

        val request = Request.Builder()
            .url(TICKETS_URL)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json, text/plain, */*")
            .header("Origin", AUTH_BASE)
            .header("Referer", "$AUTH_BASE/lyuapServer/login")
            .header("loginUserToken", loginUserToken)
            .header("loginToken", "loginToken")
            .post(form)
            .build()

        val body = http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (text.isBlank()) throw CasException("CAS 返回空响应（HTTP " + response.code + "）")
            text
        }

        val json = runCatching { JSONObject(body) }.getOrElse {
            throw CasException("CAS 返回非 JSON：${body.take(120)}")
        }
        val tgt = json.optString("tgt")
        val ticket = json.optString("ticket")
        if (tgt.isNotEmpty() && ticket.isNotEmpty()) {
            return CasTicket(tgt = tgt, ticket = ticket)
        }
        // 失败：{"data":{"code":"PASSERROR","data":"3"}}
        val data = json.optJSONObject("data")
        val code = data?.optString("code").orEmpty()
        val reason = when (code) {
            "PASSERROR" -> "学号或密码错误" + data?.optString("data").orEmpty().let { if (it.isNotEmpty()) "（已失败 $it 次）" else "" }
            "CAPTCHAERROR" -> "验证码错误（暂不支持，请稍后重试）"
            "" -> body.take(160)
            else -> code
        }
        throw CasException(reason)
    }

    private companion object {
        const val AUTH_BASE = "https://authserver.sdju.edu.cn"
        const val TICKETS_URL = "$AUTH_BASE/lyuapServer/v1/tickets"
        const val REPLAY_TAG = "lyasp"
    }
}
