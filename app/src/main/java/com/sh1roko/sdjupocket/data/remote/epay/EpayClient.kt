package com.sh1roko.sdjupocket.data.remote.epay

import com.sh1roko.sdjupocket.data.model.ElectricBill
import com.sh1roko.sdjupocket.data.model.EpayBalance
import com.sh1roko.sdjupocket.data.model.EpayException
import com.sh1roko.sdjupocket.data.model.EpayTransaction
import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder

/**
 * 校园卡电子平台（card.sdju.edu.cn/epay）客户端。
 *
 * 前置：已通过 [com.sh1roko.sdjupocket.data.remote.atrust.ATrustClient.login] 打通 aTrust，
 * 并访问过一次 card 根域（下发 sdp_app_session-443）。本类再走 epay 自己的 Spring CAS。
 */
class EpayClient(
    private val http: OkHttpClient,
    private val casClient: CasClient,
) {

    /** epay 自己的 CAS 登录（需 aTrust 已登录） */
    @Throws(EpayException::class)
    suspend fun login(username: String, password: String) = withContext(Dispatchers.IO) {
        // 1) 过一次 card 根域，让 aTrust 下发 sdp_app_session-443
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(CARD_BASE + "/")
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,*/*")
                .get()
                .build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful && response.code >= 500) {
                    throw EpayException("card 站点访问失败（HTTP " + response.code + "）")
                }
            }
        }
        // 2) epay 的 Spring CAS SSO
        val ticket = casClient.login(username, password, EPAY_CAS).ticket
        val url = EPAY_CAS + "?ticket=" + URLEncoder.encode(ticket, "UTF-8")
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,*/*")
            .get()
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw EpayException("epay CAS 落地失败（HTTP " + response.code + "）")
            }
        }
    }

    /** 余额（persontop.jsp） */
    @Throws(EpayException::class)
    suspend fun fetchBalance(): EpayBalance = withContext(Dispatchers.IO) {
        val html = getHtml("/epay/index/persontop.jsp")
        EpayHtmlParser.parseBalance(html)
    }

    /** 交易流水（tabNo=1 全部），默认抓 2 页（约 40 条） */
    @Throws(EpayException::class)
    suspend fun fetchTransactions(pages: Int = 2): List<EpayTransaction> = withContext(Dispatchers.IO) {
        val all = ArrayList<EpayTransaction>()
        for (page in 1..pages.coerceIn(1, 10)) {
            val html = getHtml("/epay/consume/query?pageNo=" + page + "&tabNo=1")
            val pageItems = EpayHtmlParser.parseTransactions(html)
            if (pageItems.isEmpty()) break
            all.addAll(pageItems)
            if (pageItems.size < 20) break
        }
        all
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
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw EpayException("电费接口失败（HTTP " + response.code + "）")
            }
            EpayHtmlParser.parseElectric(body)
        }
    }

    private fun getHtml(path: String): String {
        val request = Request.Builder()
            .url(CARD_BASE + path)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,*/*")
            .get()
            .build()
        return http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw EpayException("epay 请求失败（HTTP " + response.code + "）：" + path)
            }
            // epay 页面是 UTF-8，但用响应头 charset 兜底
            val bytes = response.body?.bytes() ?: ByteArray(0)
            val charset = response.header("Content-Type")
                ?.substringAfter("charset=", "")
                ?.trim()
                ?.trim('"')
                ?.takeIf { it.isNotEmpty() }
                ?.let { runCatching { java.nio.charset.Charset.forName(it) }.getOrNull() }
                ?: Charsets.UTF_8
            bytes.toString(charset)
        }
    }

    companion object {
        const val CARD_BASE = "https://card.sdju.edu.cn"

        /** 注意：**不能带 :443**，否则 CAS 返回 NOREGISTER */
        const val EPAY_CAS = CARD_BASE + "/epay/j_spring_cas_security_check"
    }
}
