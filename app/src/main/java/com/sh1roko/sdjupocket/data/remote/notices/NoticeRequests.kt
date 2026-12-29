package com.sh1roko.sdjupocket.data.remote.notices

import com.sh1roko.sdjupocket.contracts.notice.NoticeError
import com.sh1roko.sdjupocket.core.network.NetworkAccessDenied
import com.sh1roko.sdjupocket.core.network.ResponseTooLarge
import com.sh1roko.sdjupocket.core.network.Transport
import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

internal class Page(val url: HttpUrl, val bytes: ByteArray, val type: String) {
    fun html() = bytes.toString(Charsets.UTF_8)
}

// Host-owned network policy. Updating the adapter's directory must never expand cookie or ticket scope.
internal const val PUBLIC = "www.sdju.edu.cn"
internal const val HALL = "ehall.sdju.edu.cn"
private const val GATE = "atrust.sdju.edu.cn"
private const val SSO = "authserver.sdju.edu.cn"
private val protectedHosts = setOf(HALL, "mnews.sdju.edu.cn")
private fun HttpUrl.trustedOrigin() = isHttps && port == 443 && username.isEmpty() && password.isEmpty()
internal fun HttpUrl.isNoticeUrl() = trustedOrigin() && (host == PUBLIC || host in protectedHosts)
internal fun HttpUrl.isAuthenticatedNoticeOrigin() = trustedOrigin() &&
    (host in protectedHosts || host == GATE || host == SSO)

/** One request chain per NoticeWeb session. Login callbacks own credentials and never expose them to a transport. */
internal class NoticeRequests(
    private val guest: Transport,
    private val campus: Transport,
    private val checkOwner: () -> Unit,
    private val renew: suspend () -> Unit,
    private val ticket: suspend (HttpUrl) -> String,
    private val allowCampus: Boolean = true,
) {
    private val lock = Mutex()

    suspend fun get(link: String, limit: Int, publicOnly: Boolean = false): Page {
        val start = link.toHttpUrlOrNull()?.takeIf { it.isNoticeUrl() } ?: throw NoticeError("请在原网页查看此链接")
        var url = start
        var renewed = false
        var signedIn = false
        var exclusive = false
        try {
            repeat(14) {
                currentCoroutineContext().ensureActive()
                checkOwner()
                if (!url.isNoticeUrl() && !url.isAuthenticatedNoticeOrigin()) throw NoticeError("请在原网页查看此通知")
                if ((publicOnly || !allowCampus) && url.host != PUBLIC) throw NoticeError("校内通知暂不可用，请查看原文")
                // Public images can run concurrently. A redirect may enter the shared login flow at any hop.
                // Keep the lock through retries without resetting the original URL or the redirect budget.
                if (!exclusive && (url.host != PUBLIC || url.encodedPath == "/_redirect")) {
                    lock.lock()
                    exclusive = true
                    checkOwner()
                }
                if (url.host == GATE && url.encodedPath == "/portal/shortcut.html" && !renewed) {
                    renew()
                    renewed = true
                    url = start
                    return@repeat
                }
                if (url.host == SSO && !signedIn) {
                    val service = url.queryParameter("service")?.toHttpUrlOrNull()
                        ?.takeIf { it.isNoticeUrl() && it.host in protectedHosts }
                        ?: throw NoticeError("请在原网页完成校园认证")
                    url = service.newBuilder().addQueryParameter("ticket", ticket(service)).build()
                    signedIn = true
                    return@repeat
                }
                if (!url.isNoticeUrl() && !(url.host == GATE && url.encodedPath == "/controller/v1/public/verify")) {
                    throw NoticeError("请在原网页查看此通知")
                }
                val http = if (url.host == PUBLIC) guest else campus
                val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
                val response = try {
                    http.fetch(request, limit)
                } catch (_: ResponseTooLarge) {
                    throw NoticeError("文件较大，请打开原网页查看")
                }
                currentCoroutineContext().ensureActive()
                checkOwner()
                if (response.redirect) {
                    url = response.headers["Location"]?.let { url.resolve(it) }
                        ?: throw NoticeError("通知链接已失效")
                    return@repeat
                }
                if (response.status !in 200..299) throw NoticeError("学校网站暂时无法访问（HTTP " + response.status + "）")
                return Page(url, response.bytes, response.headers["Content-Type"].orEmpty())
            }
            throw NoticeError("校园认证未完成，请稍后重试")
        } catch (_: NetworkAccessDenied) {
            // A redirect can encounter the same denial while renewing the gateway or obtaining a ticket.
            currentCoroutineContext().ensureActive()
            checkOwner()
            throw NoticeError("无法联网，请检查应用的网络权限")
        } finally {
            if (exclusive) lock.unlock()
        }
    }
}
