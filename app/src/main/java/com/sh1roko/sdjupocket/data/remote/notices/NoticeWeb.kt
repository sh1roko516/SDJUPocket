package com.sh1roko.sdjupocket.data.remote.notices

import com.sh1roko.sdjupocket.core.network.BoundedTransport
import com.sh1roko.sdjupocket.core.network.ResponseTooLarge
import com.sh1roko.sdjupocket.core.network.interceptor
import com.sh1roko.sdjupocket.data.remote.campusPolicy
import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import com.sh1roko.sdjupocket.data.remote.atrust.ATrustClient
import com.sh1roko.sdjupocket.data.remote.atrust.ManualCookieInterceptor
import com.sh1roko.sdjupocket.data.remote.atrust.ManualCookieStore
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

internal class NoticeError(val reason: String) : IOException()
internal class Page(val url: HttpUrl, val bytes: ByteArray, val type: String) {
    fun html() = bytes.toString(Charsets.UTF_8)
}

internal const val HALL = "ehall.sdju.edu.cn"
internal const val PUBLIC = "www.sdju.edu.cn"
private const val GATE = "atrust.sdju.edu.cn"
private const val SSO = "authserver.sdju.edu.cn"
private val protectedHosts = setOf(HALL, "mnews.sdju.edu.cn")
private fun HttpUrl.trustedOrigin() = isHttps && port == 443 && username.isEmpty() && password.isEmpty()
internal fun HttpUrl.isNoticeUrl() = trustedOrigin() &&
    (host == PUBLIC || host in protectedHosts)

internal fun publicNotices() = OkHttpClient.Builder()
    .followRedirects(false).callTimeout(20, TimeUnit.SECONDS).build()

internal fun authenticatedNotices(public: OkHttpClient) = public.newBuilder()
    .addNetworkInterceptor { chain ->
        val url = chain.request().url
        if (!url.trustedOrigin() || (url.host !in protectedHosts && url.host != GATE && url.host != SSO)) {
            throw NoticeError("请在原网页查看此通知")
        }
        chain.proceed(chain.request())
    }
    .addNetworkInterceptor(campusPolicy.interceptor())
    .addNetworkInterceptor(ManualCookieInterceptor(ManualCookieStore(null)))
    .build()

/** A separate in-memory session per logged-in user. Never pass a portal cookie to the public site. */
internal class NoticeWeb(private val session: SessionStore, private val credentials: CredentialStore) {
    val owner = session.loginName
    private val generation = session.generation
    private val lock = Mutex()
    private val public = publicNotices()
    private val privateHttp = authenticatedNotices(public)
    private val guest = BoundedTransport(public)
    private val campusHttp = BoundedTransport(privateHttp)
    private val cas = CasClient(privateHttp)
    private val gateway = ATrustClient(privateHttp.newBuilder().followRedirects(true).build(), privateHttp, cas)

    fun <T> commit(write: () -> T): T = session.accounts.commit(generation) {
        checkOwner()
        write()
    }

    fun checkOwner() {
        if (owner.isBlank() || session.loginName != owner || session.generation != generation) {
            throw CancellationException("校园账号已变更")
        }
    }

    private fun account(): Pair<String, String> {
        checkOwner()
        return credentials.load()?.takeIf { it.first == session.username }
            ?: throw NoticeError("请重新登录校园账号后查看校内通知")
    }

    suspend fun get(link: String, limit: Int = 4 * 1024 * 1024): Page = withContext(Dispatchers.IO) {
        val start = link.toHttpUrlOrNull()?.takeIf { it.isNoticeUrl() } ?: throw NoticeError("请在原网页查看此链接")
        if (start.host == PUBLIC && start.encodedPath != "/_redirect") read(start, limit)
        else lock.withLock { read(start, limit) }
    }

    suspend fun campus(index: Int): NoticeList {
        val config = get(NoticeCategory.Campus.url)
        val endpoint = NoticeParser.campusEndpoint(config, index)
        return NoticeParser.campus(get(endpoint).html(), index)
    }

    private suspend fun read(start: HttpUrl, limit: Int): Page {
        var url = start
        var renewed = false
        var signedIn = false
        repeat(14) {
            currentCoroutineContext().ensureActive()
            checkOwner()
            if (!url.trustedOrigin()) throw NoticeError("请在原网页查看此通知")
            if (url.host == GATE && url.encodedPath == "/portal/shortcut.html" && !renewed) {
                val (user, password) = account()
                gateway.login(user, password)
                renewed = true
                url = start
                return@repeat
            }
            if (url.host == SSO && !signedIn) {
                val service = url.queryParameter("service")?.toHttpUrlOrNull()
                    ?.takeIf { it.isNoticeUrl() && it.host in protectedHosts }
                    ?: throw NoticeError("请在原网页完成校园认证")
                val (user, password) = account()
                val ticket = cas.login(user, password, service.toString()).ticket
                url = service.newBuilder().addQueryParameter("ticket", ticket).build()
                signedIn = true
                return@repeat
            }
            if (!url.isNoticeUrl() && !(url.host == GATE &&
                    url.encodedPath == "/controller/v1/public/verify")) {
                throw NoticeError("请在原网页查看此通知")
            }
            val http = if (url.host == PUBLIC) guest else campusHttp
            val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
            val response = try {
                http.fetch(request, limit)
            } catch (_: ResponseTooLarge) {
                throw NoticeError("文件较大，请打开原网页查看")
            }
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
    }
}
