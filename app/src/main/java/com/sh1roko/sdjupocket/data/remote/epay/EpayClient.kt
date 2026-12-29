package com.sh1roko.sdjupocket.data.remote.epay

import com.sh1roko.sdjupocket.data.model.ElectricBill
import com.sh1roko.sdjupocket.data.model.EpayBalance
import com.sh1roko.sdjupocket.data.model.EpayException
import com.sh1roko.sdjupocket.data.model.EpayTransaction
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder

/**
 * aTrust 对移动端 UA 会返回 200 + JS 挑战页（而不是 302），这里固定用桌面 Chrome UA
 * （与 tools/recon/atrust 的 Python 参考实现一致）。
 */
private const val USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

/**
 * 校园卡电子平台（card.sdju.edu.cn/epay）客户端。
 *
 * 前置：已通过 [com.sh1roko.sdjupocket.data.remote.atrust.ATrustClient.login] 打通 aTrust，
 * 并访问过一次 card 根域（下发 sdp_app_session-443）。本类再走 epay 自己的 Spring CAS。
 *
 * 注意：aTrust 对未建立 sdp 会话的站点会返回 **200 + JS 跳转**（locationUrl = .../verify?t=JWT），
 * OkHttp 不执行 JS，所以统一用 [executeFollowingWebVpn] 探测并手动跟随 verify 后重试。
 */
class EpayClient(
    private val http: OkHttpClient,
    private val casClient: CasClient,
) {

    /** epay 自己的 CAS 登录（需 aTrust 已登录） */
    @Throws(EpayException::class)
    suspend fun login(username: String, password: String) = withContext(Dispatchers.IO) {
        // 1) 过一次 card 根域，让 aTrust 下发 sdp_app_session-443
        val primeRequest = Request.Builder()
            .url(CARD_BASE + "/")
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,*/*")
            .get()
            .build()
        executeFollowingWebVpn(primeRequest).use { response ->
            val body = runCatching { response.peekBody(PEEK_LIMIT).string() }.getOrDefault("")
            if (response.code >= 500) {
                throw EpayException("card 站点访问失败（HTTP " + response.code + "）")
            }
            requireRealCardPage("预热 card 根域", response, body)
        }
        // 2) epay 的 Spring CAS SSO
        val ticket = casClient.login(username, password, EPAY_CAS).ticket
        val callbackUrl = EPAY_CAS.toHttpUrl().newBuilder()
            .addQueryParameter("ticket", ticket)
            .build()
            .toString()
        val request = Request.Builder()
            .url(callbackUrl)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,*/*")
            .get()
            .build()
        executeFollowingWebVpn(request).use { response ->
            val body = runCatching { response.peekBody(PEEK_LIMIT).string() }.getOrDefault("")
            if (!response.isSuccessful) {
                throw EpayException("epay CAS 落地失败（HTTP " + response.code + "）")
            }
            requireRealCardPage("epay CAS 落地", response, body)
        }
    }

    /**
     * 校验最终确实落在 card 域的页面上，而不是 aTrust 的 200+JS 挑战页。
     * 之前只看 HTTP 200 会把挑战页误判成「epay ok」。
     */
    private fun requireRealCardPage(step: String, response: okhttp3.Response, body: String) {
        val challenge = body.contains(VERIFY_PATH) || body.contains("locationUrl")
        if (challenge || EpayHtmlParser.isSessionChallenge(body)) {
            throw EpayException(step + " 命中 aTrust 挑战页（sdp_app_session 未建立）")
        }
        if (response.request.url.host != CARD_HOST) {
            throw EpayException("未能进入校园卡服务，请稍后重试")
        }
    }

    /** 余额（persontop.jsp） */
    @Throws(EpayException::class)
    suspend fun fetchBalance(): EpayBalance = withContext(Dispatchers.IO) {
        val html = getHtml("/epay/index/persontop.jsp")
        EpayHtmlParser.parseBalance(html)
    }

    /** 交易流水（tabNo=3 成功），默认抓 2 页（约 40 条） */
    @Throws(EpayException::class)
    suspend fun fetchTransactions(pages: Int = 2): List<EpayTransaction> = withContext(Dispatchers.IO) {
        val all = ArrayList<EpayTransaction>()
        for (page in 1..pages.coerceIn(1, 10)) {
            val pageItems = fetchTransactionPage(page)
            if (pageItems.isEmpty()) break
            all.addAll(pageItems)
            if (pageItems.size < TRANSACTIONS_PER_PAGE) break
        }
        all
    }

    /** 交易流水的某一页（按时间倒序，每页 [TRANSACTIONS_PER_PAGE] 条；不满一页就是最后一页） */
    @Throws(EpayException::class)
    suspend fun fetchTransactionPage(page: Int): List<EpayTransaction> = withContext(Dispatchers.IO) {
        EpayHtmlParser.parseTransactions(getHtml("/epay/consume/query?pageNo=$page&tabNo=3"))
    }

    /** 宿舍剩余电量（queryelectricbill） */
    @Throws(EpayException::class)
    suspend fun queryElectric(roomNo: String): ElectricBill = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
            .add("sysid", "1")
            .add("roomNo", roomNo)
            .build()
        val request = Request.Builder()
            .url(CARD_BASE + "/epay/electric_simple/queryelectricbill")
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json, text/plain, */*")
            .header("X-Requested-With", "XMLHttpRequest")
            .post(form)
            .build()
        executeFollowingWebVpn(request).use { response ->
            if (!response.isSuccessful) {
                throw EpayException("电费接口失败（HTTP " + response.code + "）")
            }
            val body = response.boundedBody().string()
            if (body.contains(ATRUST_PORTAL_MARKER)) {
                throw EpayException("校园卡会话已过期")
            }
            EpayHtmlParser.parseElectric(body)
        }
    }

    private fun okhttp3.Response.boundedBody(): okhttp3.ResponseBody {
        val content = body ?: throw EpayException("epay 返回空响应")
        if (content.source().request(MAX_RESPONSE_BYTES + 1)) throw EpayException("epay 响应过大")
        return content
    }

    private fun getHtml(path: String): String {
        val request = Request.Builder()
            .url(CARD_BASE + path)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,*/*")
            .get()
            .build()
        return executeFollowingWebVpn(request).use { response ->
            android.util.Log.i(
                "EpayHttp",
                "GET " + path + " -> " + response.code + " " + response.header("Content-Type") +
                    " len=" + (response.body?.contentLength() ?: -1),
            )
            if (!response.isSuccessful) {
                throw EpayException("epay 请求失败（HTTP " + response.code + "）")
            }
            val bytes = response.boundedBody().bytes()
            if (String(bytes, Charsets.UTF_8).contains(ATRUST_PORTAL_MARKER)) {
                throw EpayException("校园卡会话已过期")
            }
            val charset = response.header("Content-Type")
                ?.substringAfter("charset=", "")
                ?.trim()
                ?.trim('"')
                ?.takeIf { it.isNotEmpty() }
                ?.let { runCatching { java.nio.charset.Charset.forName(it) }.getOrNull() }
                ?: Charsets.UTF_8
            bytes.toString(charset).also {
                if (EpayHtmlParser.isSessionChallenge(it)) throw EpayException("校园卡会话已过期")
            }
        }
    }

    /**
     * 探测 aTrust 的 200+JS 拦截页；命中则手动 GET verify（落地 sdp_app_session）后重试原请求一次。
     */
    private fun executeFollowingWebVpn(request: Request): okhttp3.Response {
        var response = http.newCall(request).execute()
        var attempt = 0
        while (attempt < MAX_VERIFY_FOLLOWS) {
            val peek = runCatching { response.peekBody(PEEK_LIMIT).string() }.getOrDefault("")
            if (!peek.contains(VERIFY_PATH)) return response
            val verifyUrl = VERIFY_JS_REGEX.find(peek)?.groupValues?.get(1)?.replace("&amp;", "&")
            if (verifyUrl == null) {
                android.util.Log.w("EpayHttp", "unrecognized aTrust intercept page")
                response.close()
                throw EpayException("aTrust 返回了无法识别的拦截页")
            }
            android.util.Log.i("EpayHttp", "webvpn intercept, follow verify (" + (attempt + 1) + ")")
            response.close()
            runCatching {
                http.newCall(
                    Request.Builder()
                        .url(verifyUrl)
                        .header("User-Agent", USER_AGENT)
                        .header("Accept", "text/html,application/xhtml+xml,*/*")
                        .get()
                        .build(),
                ).execute().use { verifyResponse ->
                    val body = verifyResponse.body?.string().orEmpty()
                    android.util.Log.i(
                        "EpayHttp",
                        "verify -> " + verifyResponse.code + " len=" + body.length,
                    )
                }
            }
            response = http.newCall(request).execute()
            attempt++
        }
        return response
    }

    companion object {
        private const val PEEK_LIMIT = 8192L

        /** aTrust 会话失效时会把请求 307 到门户 login 页，正文里带这个路径 */
        private const val ATRUST_PORTAL_MARKER = "portal/shortcut.html"
        private const val VERIFY_PATH = "controller/v1/public/verify"
        private const val MAX_RESPONSE_BYTES = 2L * 1024 * 1024
        private const val MAX_VERIFY_FOLLOWS = 3
        /** aTrust 拦截页里的 JS 跳转地址：locationUrl = "https://..." */
        private val VERIFY_JS_REGEX = Regex("locationUrl\\s*=\\s*\"([^\"]+)\"")

        /** epay 流水页每页的条数 */
        const val TRANSACTIONS_PER_PAGE = 20

        const val CARD_BASE = "https://card.sdju.edu.cn"
        private const val CARD_HOST = "card.sdju.edu.cn"

        /** 注意：**不能带 :443**，否则 CAS 返回 NOREGISTER */
        const val EPAY_CAS = CARD_BASE + "/epay/j_spring_cas_security_check"
    }
}
