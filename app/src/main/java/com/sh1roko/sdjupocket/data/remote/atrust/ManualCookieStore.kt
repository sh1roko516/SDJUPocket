package com.sh1roko.sdjupocket.data.remote.atrust

import com.sh1roko.sdjupocket.data.local.EpaySessionStore

/**
 * 手写 cookie 表：host -> (name -> value)，**只在 aTrust + epay 链路上使用**。
 *
 * 不走 OkHttp CookieJar 的原因：这条链路的 cookie 是 host-only 的
 * （sid / sid.sig / sdp_app_session-443 / sdp_app_session-legacy-443 / JSESSIONID ...），
 * OkHttp 的持久化会丢 domain；手写表与 node/requests 行为一致，且可以逐跳打印。
 *
 * 保存规则：有 Domain 属性就存到该 host（去掉前导点），否则存到响应请求的 host。
 * 发送规则：按请求 host **精确匹配**拼 Cookie 头。
 */
class ManualCookieStore(private val store: EpaySessionStore) {

    private val hostCookies = LinkedHashMap<String, LinkedHashMap<String, String>>()

    init {
        load()
    }

    @Synchronized
    fun save(requestHost: String, setCookieHeaders: List<String>) {
        if (setCookieHeaders.isEmpty()) return
        setCookieHeaders.forEach { raw ->
            val firstPair = raw.substringBefore(';')
            val eq = firstPair.indexOf('=')
            if (eq <= 0) return@forEach
            val name = firstPair.substring(0, eq).trim()
            val value = firstPair.substring(eq + 1).trim()
            if (name.isEmpty()) return@forEach
            val domainAttr = DOMAIN_REGEX.find(raw)?.groupValues?.get(1)?.trim()?.removePrefix(".")
            val targetHost = domainAttr?.takeIf { it.isNotEmpty() } ?: requestHost
            hostCookies.getOrPut(targetHost) { LinkedHashMap() }[name] = value
        }
        persist()
    }

    @Synchronized
    fun cookieHeader(host: String): String? {
        val bucket = hostCookies[host] ?: return null
        if (bucket.isEmpty()) return null
        return bucket.entries.joinToString("; ") { it.key + "=" + it.value }
    }

    /** 调试用：[(host, names)] */
    @Synchronized
    fun summary(): List<String> =
        hostCookies.map { (host, map) -> host + ": " + map.keys.joinToString(",") }

    @Synchronized
    fun clear() {
        hostCookies.clear()
        store.cookieSnapshot = ""
    }

    private fun persist() {
        val lines = ArrayList<String>()
        hostCookies.forEach { (host, map) ->
            map.forEach { (name, value) -> lines.add(host + "\t" + name + "\t" + value) }
        }
        store.cookieSnapshot = lines.joinToString("\n")
    }

    private fun load() {
        val snapshot = store.cookieSnapshot
        if (snapshot.isBlank()) return
        snapshot.split("\n").forEach { line ->
            val parts = line.split("\t")
            if (parts.size < 3) return@forEach
            hostCookies.getOrPut(parts[0]) { LinkedHashMap() }[parts[1]] = parts[2]
        }
    }

    private companion object {
        private val DOMAIN_REGEX = Regex("(?i)domain=([^;]+)")
    }
}
