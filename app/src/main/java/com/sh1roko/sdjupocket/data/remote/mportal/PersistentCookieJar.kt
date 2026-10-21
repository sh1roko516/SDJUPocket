package com.sh1roko.sdjupocket.data.remote.mportal

import com.sh1roko.sdjupocket.data.local.SessionStore
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 极简 CookieJar：内存 + SharedPreferences 持久化。
 * mportal 登录成功后需要沿用 SESSION / JSESSIONIDHTHMOBILE，重启 App 免登录靠它。
 */
class PersistentCookieJar(private val store: SessionStore) : CookieJar {

    private val cookies = LinkedHashMap<String, MutableList<Cookie>>()

    init {
        load()
    }

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val host = url.host
        val list = this.cookies.getOrPut(host) { mutableListOf() }
        cookies.forEach { newCookie ->
            list.removeAll { it.name == newCookie.name && it.path == newCookie.path }
            list.add(newCookie)
        }
        persist()
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        val list = cookies[url.host] ?: return emptyList()
        list.removeAll { it.expiresAt < now }
        return list
    }

    @Synchronized
    fun clear() {
        cookies.clear()
        store.cookieSnapshot = ""
    }

    private fun persist() {
        val serialized = cookies.values.flatten().joinToString("\n") { it.toString() }
        store.cookieSnapshot = serialized
    }

    private fun load() {
        val snapshot = store.cookieSnapshot
        if (snapshot.isBlank()) return
        val base = "https://mportal.sdju.edu.cn".toHttpUrlOrNull() ?: return
        snapshot.split("\n").filter { it.isNotBlank() }.forEach { line ->
            val cookie = Cookie.parse(base, line) ?: return@forEach
            cookies.getOrPut(cookie.domain) { mutableListOf() }.add(cookie)
        }
    }
}
