package com.sh1roko.sdjupocket.data.remote.mportal

import com.sh1roko.sdjupocket.data.model.DadaCode
import com.sh1roko.sdjupocket.data.model.MportalException
import com.sh1roko.sdjupocket.data.model.MportalUser
import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.net.URLEncoder

/**
 * 融合门户 mportal 客户端（CAS ticket 换会话 + 业务接口）。
 *
 * 注意：契约文档说响应是 GBK，但实测 2026-10 服务端返回 UTF-8（Content-Type: application/json）。
 * 这里先按 Content-Type 的 charset，再 UTF-8，最后 GBK 兜底，两种情况都能解。
 */
class MportalClient(private val http: OkHttpClient) {

    /** CAS ticket 落地为 mportal 会话（SESSION cookie 由 CookieJar 自动保存） */
    @Throws(MportalException::class)
    fun exchangeTicket(ticket: String) {
        val url = "$BASE/application/mobile/casLogin?ticket=" + URLEncoder.encode(ticket, "UTF-8")
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw MportalException("mportal 会话建立失败：HTTP " + response.code)
        }
    }

    @Throws(MportalException::class)
    fun getUser(): MportalUser {
        val request = Request.Builder()
            .url("$BASE/application/mobile/getMobileCasUser")
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json, text/plain, */*")
            .get()
            .build()
        val json = executeJson(request)
        val data = json.optJSONObject("data") ?: throw MportalException("用户信息为空：$json")
        return MportalUser(
            userName = data.optString("userName"),
            loginName = data.optString("loginName"),
        )
    }

    /** 达达码：POST 空表单即可 */
    @Throws(MportalException::class)
    fun fetchDadaCode(): DadaCode {
        val request = Request.Builder()
            .url("$BASE/application/mobile/dada/getDadaQrcode")
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json, text/plain, */*")
            .header("Referer", "$BASE/mobile/portal/")
            .post(FormBody.Builder().build())
            .build()
        val json = executeJson(request)
        val data = json.optJSONObject("data") ?: throw MportalException("达达码为空：$json")
        val qrcode = data.optString("qrcode")
        if (qrcode.isEmpty()) throw MportalException("达达码内容为空（可能未登录会话已过期）")
        return DadaCode(qrcode = qrcode, code = data.optString("code"))
    }

    @Throws(MportalException::class)
    private fun executeJson(request: Request): JSONObject {
        http.newCall(request).execute().use { response ->
            val text = readText(response)
            val json = runCatching { JSONObject(text) }.getOrElse {
                throw MportalException("mportal 返回非 JSON（HTTP " + response.code + "）：" + text.take(160))
            }
            val code = json.optInt("code", -1)
            if (code != 0) {
                val msg = json.optString("msg").ifEmpty { "接口返回 code=$code" }
                throw MportalException(msg)
            }
            return json
        }
    }

    /** 按 Content-Type charset → UTF-8 → GBK 的顺序解码 */
    private fun readText(response: Response): String {
        val bytes = response.body?.bytes() ?: return ""
        val charsetName = response.header("Content-Type")?.substringAfter("charset=", "")?.trim()?.trim('"')
        val charsets = buildList {
            if (!charsetName.isNullOrEmpty()) add(runCatching { java.nio.charset.Charset.forName(charsetName) }.getOrNull())
            add(Charsets.UTF_8)
            add(java.nio.charset.Charset.forName("GBK"))
        }.filterNotNull()
        for (charset in charsets) {
            val decoder = charset.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            runCatching { decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString() }
                .onSuccess { return it }
        }
        return bytes.toString(Charsets.UTF_8)
    }

    companion object {
        const val BASE = "https://mportal.sdju.edu.cn"

        /** CAS 登录时使用的 service（绑定 mportal 会话） */
        const val CAS_SERVICE = "$BASE/application/mobile/casLogin"
    }
}
