package com.sh1roko.sdjupocket.dev.sdju

import com.sh1roko.sdjupocket.adapters.sdju.academic.SdjuAcademicPage
import com.sh1roko.sdjupocket.adapters.sdju.academic.SdjuAcademicSession
import com.sh1roko.sdjupocket.core.common.boundedJsonObject
import com.sh1roko.sdjupocket.core.network.consumeCancellable
import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray

/**
 * Same CAS handoff as the stable JwglWeb, scoped to a single connect or refresh.
 * The password exists only for connect(). The separate CAS call never uses this cookie jar.
 */
internal class JwglAcademicWeb(private val client: OkHttpClient) : SdjuAcademicSession, CookieJar {
    private val cookies = mutableListOf<Cookie>()
    private val web = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .cookieJar(this)
        .build()

    override fun loadForRequest(url: HttpUrl): List<Cookie> =
        if (url.schoolOrigin()) cookies.filter { it.expiresAt > System.currentTimeMillis() && it.matches(url) }
        else emptyList()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!url.schoolOrigin()) return
        for (cookie in cookies) {
            this.cookies.removeAll {
                it.name == cookie.name && it.path == cookie.path && it.domain == cookie.domain
            }
            if (cookie.expiresAt > System.currentTimeMillis()) this.cookies.add(cookie)
        }
    }

    fun snapshot(): String {
        val live = cookies.filter { it.expiresAt > System.currentTimeMillis() }
        if (live.isEmpty()) throw LoginRequired()
        // Set-Cookie form preserves path, host-only, secure and original absolute expiry.
        return JSONArray(live.map { it.toString() }).toString().also { require(it.length <= 32_768) }
    }

    fun restore(snapshot: String) {
        val saved = JSONArray(snapshot)
        for (index in 0 until saved.length()) {
            val cookie = Cookie.parse(ROOT, saved.getString(index)) ?: throw LoginRequired()
            if (cookie.expiresAt > System.currentTimeMillis()) cookies += cookie
        }
        if (cookies.isEmpty()) throw LoginRequired()
    }

    suspend fun connect(username: String, password: String): String {
        fetch("$BASE/login".toHttpUrl(), signingIn = true)
        val ticket = CasClient(client).loginCancellable(username, password, "$BASE/sso/login").ticket
        val callback = "$BASE/sso/login".toHttpUrl().newBuilder().addQueryParameter("ticket", ticket).build()
        fetch(callback, signingIn = true)
        val menu = login()
        // Verify the authenticated menu before the caller replaces a previous session.
        val wrapper = boundedJsonObject("""{"menu":$menu}""", maxDepth = 32)
        require(wrapper.length() == 1 && wrapper.optJSONArray("menu") != null)
        return snapshot()
    }

    override suspend fun login(): String {
        val menu = fetch("$BASE/home/menu".toHttpUrl()).body
        // Some installations reply to an expired cookie with a 200 HTML login form.
        if (menu.trimStart().startsWith('<')) throw LoginRequired()
        return menu
    }

    override suspend fun read(path: String, referer: String?): SdjuAcademicPage =
        fetch(studentUrl(path), referer?.let(::studentUrl))

    private suspend fun fetch(start: HttpUrl, from: HttpUrl? = null, signingIn: Boolean = false): SdjuAcademicPage {
        var url = start
        repeat(8) {
            currentCoroutineContext().ensureActive()
            if (!url.schoolOrigin() || !signingIn && !url.studentPage() && url.encodedPath != "/home/menu") {
                throw LoginRequired()
            }
            val request = Request.Builder().url(url).header("User-Agent", USER_AGENT)
                .header("Referer", (from ?: ROOT).toString()).build()
            val page = web.newCall(request).consumeCancellable { response ->
                if (response.isRedirect) {
                    url = response.header("Location")?.let { url.resolve(it) } ?: throw LoginRequired()
                    return@consumeCancellable null
                }
                if (response.code == 401 || response.code == 403) throw LoginRequired()
                if (!response.isSuccessful) throw IOException()
                val body = response.body ?: throw IOException()
                if (body.source().request(12L * 1024 * 1024 + 1)) throw IOException()
                SdjuAcademicPage(url.encodedPath, body.string())
            }
            if (page != null) return page
        }
        throw LoginRequired()
    }

    private companion object {
        private const val BASE = "https://jwgl.sdju.edu.cn"
        private val ROOT = BASE.toHttpUrl()

        fun HttpUrl.schoolOrigin() = isHttps && host == ROOT.host && port == ROOT.port &&
            username.isEmpty() && password.isEmpty() && fragment == null

        fun HttpUrl.studentPage() = encodedPath.startsWith("/for-std/") &&
            pathSegments.none { part -> part.any { it == '/' || it == '\\' || it.isISOControl() } }

        fun studentUrl(path: String): HttpUrl {
            val url = ROOT.resolve(path)
            if (!path.startsWith("/for-std/") || path.any { it == '\\' || it.isISOControl() } ||
                url == null || !url.schoolOrigin() || !url.studentPage()
            ) throw IOException()
            return url
        }
    }
}
