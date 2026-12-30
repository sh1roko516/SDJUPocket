package com.sh1roko.sdjupocket.data.remote.mportal

import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.remote.SchoolCookieScope
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import kotlinx.coroutines.asContextElement

/**
 * 极简 CookieJar：内存 + SharedPreferences 持久化。
 *
 * 两个关键点：
 * 1) **按 cookie.domain 分桶**（不是请求 host）：aTrust verify 会在 atrust 域响应里下发
 *    Domain=card.sdju.edu.cn 的 sdp_app_session-443，按请求 host 存会永远发不回 card 域。
 * 2) 持久化时**显式记下 domain**：OkHttp 的 [Cookie.toString] 对 host-only cookie 会省略 domain，
 *    只用它做快照会把 sid / sdp_app_session 全部还原成同一个 host，重启后 aTrust 会话就丢了。
 */
class PersistentCookieJar(private val store: SessionStore? = null) : CookieJar {

    private val cookies = LinkedHashMap<String, MutableList<Cookie>>()
    private var generation = 0L
    private val requestGeneration = ThreadLocal<Long>()

    @Synchronized
    fun currentGeneration(): Long = generation

    fun requestContext(generation: Long) = requestGeneration.asContextElement(generation)

    @Synchronized
    internal fun hasCookies() = cookies.values.any { list -> list.any { it.expiresAt > System.currentTimeMillis() } }

    /** Publish a verified sign-in. An unsuccessful attempt never changes the live jar. */
    @Synchronized
    internal fun replaceFrom(temporary: PersistentCookieJar) {
        generation++
        cookies.clear()
        temporary.cookies.forEach { (host, values) -> cookies[host] = values.toMutableList() }
        persist()
    }

    fun intercept(chain: Interceptor.Chain): Response {
        val previous = requestGeneration.get()
        val value = previous ?: currentGeneration()
        if (value != currentGeneration() || !SchoolCookieScope.current()) throw java.io.IOException("会话已失效")
        requestGeneration.set(value)
        try {
            return chain.proceed(chain.request())
        } finally {
            if (previous == null) requestGeneration.remove() else requestGeneration.set(previous)
        }
    }

    init {
        load()
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) =
        SchoolCookieScope.save { saveCurrent(url, cookies) }

    @Synchronized
    private fun saveCurrent(url: HttpUrl, cookies: List<Cookie>) {
        if (requestGeneration.get()?.let { it != generation } == true) return
        cookies.forEach { newCookie ->
            val key = newCookie.domain.ifEmpty { url.host }
            val list = this.cookies.getOrPut(key) { mutableListOf() }
            list.removeAll { it.name == newCookie.name && it.path == newCookie.path }
            list.add(newCookie)
        }
        persist()
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        if (!SchoolCookieScope.current()) return emptyList()
        if (requestGeneration.get()?.let { it != generation } == true) return emptyList()
        val now = System.currentTimeMillis()
        val result = ArrayList<Cookie>()
        cookies.values.forEach { list ->
            list.removeAll { it.expiresAt < now }
            list.forEach { cookie ->
                if (cookie.matches(url)) result.add(cookie)
            }
        }
        return result
    }

    @Synchronized
    fun clear() {
        generation++
        cookies.clear()
        store?.cookieSnapshot = ""
    }

    private fun persist() {
        val now = System.currentTimeMillis()
        val lines = ArrayList<String>()
        cookies.forEach { (domain, list) ->
            list.removeAll { it.expiresAt < now }
            list.forEach { cookie ->
                // 第一列显式保存 domain，第二列是 okhttp 的标准序列化
                lines.add(cookie.domain.ifEmpty { domain } + "\t" + cookie.toString())
            }
        }
        store?.cookieSnapshot = lines.joinToString("\n")
    }

    private fun load() {
        val snapshot = store?.cookieSnapshot ?: return
        if (snapshot.isBlank()) return
        snapshot.split("\n").filter { it.isNotBlank() }.forEach { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) return@forEach
            val domain = line.substring(0, tab).removePrefix(".")
            val rest = line.substring(tab + 1)
            val base = ("https://" + domain + "/").toHttpUrlOrNull() ?: return@forEach
            val cookie = Cookie.parse(base, rest) ?: return@forEach
            cookies.getOrPut(cookie.domain) { mutableListOf() }.add(cookie)
        }
    }
}
