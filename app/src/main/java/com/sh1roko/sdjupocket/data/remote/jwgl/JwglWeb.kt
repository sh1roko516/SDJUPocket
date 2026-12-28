package com.sh1roko.sdjupocket.data.remote.jwgl

import com.sh1roko.sdjupocket.core.network.consumeCancellable
import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.jsoup.Jsoup

internal class AcademicError(val notice: String) : IOException()
internal class WebExpired : IOException()

internal class WebPage(val url: HttpUrl, val body: String) {
    val doc by lazy { Jsoup.parse(body, url.toString()) }
}

/** One student per instance. All calls are serialized by the academic repository. */
internal class JwglWeb(private val session: SessionStore, private val credentials: CredentialStore) {
    val owner = session.loginName
    val ownerName = session.userName
    private val generation = session.generation
    private val cookies = mutableListOf<Cookie>()
    // Opening an offline snapshot does not need a network stack.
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

    fun <T> commit(write: () -> T): T = session.accounts.commit(generation) {
        checkOwner()
        write()
    }

    fun checkOwner() {
        if (owner.isBlank() || owner != session.loginName || generation != session.generation) {
            throw CancellationException("校园账号已切换")
        }
    }

    suspend fun login(): JSONArray {
        currentCoroutineContext().ensureActive()
        checkOwner()
        cookies.clear()
        val saved = credentials.load()?.takeIf { it.first == session.username }
            ?: throw AcademicError("请重新登录校园账号后再查询教务信息")
        read("$BASE/login", signingIn = true)
        checkOwner()
        currentCoroutineContext().ensureActive()
        val ticket = CasClient(http).loginCancellable(saved.first, saved.second, "$BASE/sso/login").ticket
        val callback = "$BASE/sso/login".toHttpUrl().newBuilder().addQueryParameter("ticket", ticket).build()
        read(callback.toString(), signingIn = true)
        return JSONArray(read("$BASE/home/menu").body)
    }

    suspend fun read(path: String, from: HttpUrl? = null, signingIn: Boolean = false): WebPage {
        var url = (from ?: ROOT).resolve(path) ?: throw AcademicError("教务链接无效")
        repeat(8) {
            currentCoroutineContext().ensureActive()
            checkOwner()
            if (!url.isHttps || url.host != ROOT.host || url.port != 443 || url.username.isNotEmpty() ||
                url.password.isNotEmpty()) throw WebExpired()
            if (!signingIn && !url.encodedPath.startsWith("/for-std/") && url.encodedPath != "/home/menu") {
                throw WebExpired()
            }
            val request = Request.Builder().url(url).header("User-Agent", USER_AGENT)
                .header("Referer", (from ?: ROOT).toString()).build()
            val page = http.newCall(request).consumeCancellable { response ->
                checkOwner()
                if (response.isRedirect) {
                    url = response.header("Location")?.let { url.resolve(it) } ?: throw WebExpired()
                    return@consumeCancellable null
                }
                if (response.code == 401) throw WebExpired()
                if (!response.isSuccessful) throw AcademicError("教务系统暂时无法访问（HTTP " + response.code + "）")
                val body = response.body ?: throw IOException()
                if (body.source().request(12L * 1024 * 1024 + 1)) throw AcademicError("教务响应过大，请稍后重试")
                WebPage(url, body.string())
            }
            if (page != null) return page
        }
        throw WebExpired()
    }

    companion object {
        const val BASE = "https://jwgl.sdju.edu.cn"
        val ROOT = BASE.toHttpUrl()
    }
}
