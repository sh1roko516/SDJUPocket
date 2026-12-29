package com.sh1roko.sdjupocket.data.remote.jwgl

import com.sh1roko.sdjupocket.adapters.sdju.academic.SdjuAcademicPage
import com.sh1roko.sdjupocket.adapters.sdju.academic.SdjuAcademicSession
import com.sh1roko.sdjupocket.adapters.sdju.academic.SdjuSessionExpired
import com.sh1roko.sdjupocket.contracts.academic.AcademicError
import com.sh1roko.sdjupocket.contracts.academic.AcademicReadGuard
import com.sh1roko.sdjupocket.core.network.consumeCancellable
import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.model.CasException
import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import com.sh1roko.sdjupocket.data.session.AcademicAccount
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.currentCoroutineContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** Host-owned authenticated transport. The native school adapter never receives login secrets. */
internal class JwglWeb(
    private val session: SessionStore,
    private val credentials: CredentialStore,
    private val account: AcademicAccount,
) : SdjuAcademicSession {
    private val cookies = mutableListOf<Cookie>()
    private val http by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(18, TimeUnit.SECONDS)
            .cookieJar(object : CookieJar {
                override fun loadForRequest(url: HttpUrl): List<Cookie> =
                    cookies.filter { it.expiresAt > System.currentTimeMillis() && it.matches(url) }

                override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                    for (cookie in cookies) {
                        this@JwglWeb.cookies.removeAll {
                            it.name == cookie.name && it.path == cookie.path && it.domain == cookie.domain
                        }
                        this@JwglWeb.cookies.add(cookie)
                    }
                }
            }).build()
    }

    // Recheck the reader after each suspension, including redirects and the CAS hand-off.
    private suspend fun checkAccess() {
        AcademicReadGuard.check()
        account.check(currentCoroutineContext())
    }

    override suspend fun login(): String {
        checkAccess()
        cookies.clear()
        val saved = credentials.load()?.takeIf { it.first == session.username }
            ?: throw AcademicError("请重新登录校园账号后再查询教务信息")
        fetch("$BASE/login".toHttpUrl(), signingIn = true)
        checkAccess()
        val ticket = try {
            CasClient(http).loginCancellable(saved.first, saved.second, "$BASE/sso/login").ticket
        } catch (_: CasException) {
            throw AcademicError("统一认证未通过，请检查校园账号登录状态")
        }
        val callback = "$BASE/sso/login".toHttpUrl().newBuilder().addQueryParameter("ticket", ticket).build()
        fetch(callback, signingIn = true)
        return fetch("$BASE/home/menu".toHttpUrl()).body
    }

    override suspend fun read(path: String, referer: String?): SdjuAcademicPage {
        return fetch(schoolUrl(path), referer?.let(::schoolUrl))
    }

    private suspend fun fetch(start: HttpUrl, from: HttpUrl? = null, signingIn: Boolean = false): SdjuAcademicPage {
        var url = start
        val context = currentCoroutineContext()
        repeat(8) {
            checkAccess()
            if (!url.isSchoolOrigin()) throw SdjuSessionExpired()
            if (!signingIn && !url.isStudentPage() && url.encodedPath != "/home/menu") {
                throw SdjuSessionExpired()
            }
            val request = Request.Builder().url(url).header("User-Agent", USER_AGENT)
                .header("Referer", (from ?: ROOT).toString()).build()
            val page = http.newCall(request).consumeCancellable { response ->
                account.check(context)
                if (response.isRedirect) {
                    url = response.header("Location")?.let { url.resolve(it) } ?: throw SdjuSessionExpired()
                    return@consumeCancellable null
                }
                if (response.code == 401) throw SdjuSessionExpired()
                if (!response.isSuccessful) throw AcademicError("教务系统暂时无法访问（HTTP " + response.code + "）")
                val body = response.body ?: throw IOException()
                if (body.source().request(12L * 1024 * 1024 + 1)) throw AcademicError("教务响应过大，请稍后重试")
                SdjuAcademicPage(url.encodedPath, body.string())
            }
            if (page != null) {
                checkAccess()
                return page
            }
        }
        throw SdjuSessionExpired()
    }

    companion object {
        // Keep the destination of login tickets independent of the imported parser.
        private const val BASE = "https://jwgl.sdju.edu.cn"
        private val ROOT = BASE.toHttpUrl()

        private fun HttpUrl.isSchoolOrigin() = isHttps && host == ROOT.host && port == ROOT.port &&
            username.isEmpty() && password.isEmpty()

        private fun HttpUrl.isStudentPage() = encodedPath.startsWith("/for-std/") &&
            pathSegments.none { part -> part.any { it == '/' || it == '\\' || it.isISOControl() } }

        internal fun schoolUrl(path: String): HttpUrl {
            val url = ROOT.resolve(path)
            if (!path.startsWith("/for-std/") || path.any { it == '\\' || it.isISOControl() } ||
                url == null || !url.isSchoolOrigin() || !url.isStudentPage() || url.fragment != null
            ) throw AcademicError("教务链接无效")
            return url
        }
    }
}
