package com.sh1roko.sdjupocket.data.remote.atrust

import com.sh1roko.sdjupocket.data.local.EpaySessionStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.remote.SchoolCookieScope
import kotlinx.coroutines.asContextElement

/**
 * 手写 cookie 表：host -> (name -> value)，**用于校园网认证。资讯通知使用独立内存实例，不写入一卡通会话**。
 *
 * 不走 OkHttp CookieJar 的原因：这条链路的 cookie 是 host-only 的
 * （sid / sid.sig / sdp_app_session-443 / sdp_app_session-legacy-443 / JSESSIONID ...），
 * OkHttp 的持久化会丢 domain；手写表与 node/requests 行为一致，且可以逐跳打印。
 *
 * 只接受本主机设置的 Cookie，以及 aTrust 在 verify 回调里发给校内服务的 Cookie。
 * 发送规则：按请求 host **精确匹配**拼 Cookie 头。
 */
class ManualCookieStore(
    private val store: EpaySessionStore?,
    /** 旧版（OkHttp CookieJar）会话，用于一次性迁移 aTrust/card cookie，避免用户重新登录 */
    private val legacyStore: SessionStore? = null,
) {

    private val hostCookies = LinkedHashMap<String, LinkedHashMap<String, String>>()
    private var generation = 0L
    private val requestGeneration = ThreadLocal<Long>()

    @Synchronized
    fun currentGeneration(): Long = generation

    fun requestContext(generation: Long) = requestGeneration.asContextElement(generation)

    fun requestGeneration(): Long = requestGeneration.get() ?: currentGeneration()

    @Synchronized
    fun isCurrent(value: Long): Boolean = value == generation

    @Synchronized
    fun commit(value: Long, block: () -> Unit): Boolean {
        if (value != generation) return false
        block()
        return true
    }

    init {
        load()
        migrateLegacyCookies()
    }

    /**
     * 旧版本把 cookie 存在 mportal 的 CookieJar 快照里，格式是 host + TAB + cookie 属性串。
     * 只迁移 aTrust / card 两个域，迁移完立即 persist。
     */
    private fun migrateLegacyCookies() {
        if (hostCookies.isNotEmpty()) return
        val legacy = legacyStore?.cookieSnapshot ?: return
        if (legacy.isBlank()) return
        var imported = 0
        legacy.split("\n").forEach { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) return@forEach
            val host = line.substring(0, tab).trim().removePrefix(".")
            if (host != "atrust.sdju.edu.cn" && host != "card.sdju.edu.cn") return@forEach
            val firstPair = line.substring(tab + 1).substringBefore(';')
            val eq = firstPair.indexOf('=')
            if (eq <= 0) return@forEach
            val name = firstPair.substring(0, eq).trim()
            val value = firstPair.substring(eq + 1).trim()
            if (name.isEmpty() || value.isEmpty()) return@forEach
            hostCookies.getOrPut(host) { LinkedHashMap() }[name] = value
            imported++
        }
        if (imported > 0) {
            android.util.Log.i("EpayHttp", "migrated " + imported + " legacy cookies: " + summary())
            persist()
        }
    }

    fun save(requestHost: String, setCookieHeaders: List<String>, requestGeneration: Long) =
        SchoolCookieScope.save { saveCurrent(requestHost, setCookieHeaders, requestGeneration) }

    @Synchronized
    private fun saveCurrent(requestHost: String, setCookieHeaders: List<String>, requestGeneration: Long) {
        if (generation != requestGeneration) return
        if (setCookieHeaders.isEmpty()) return
        setCookieHeaders.forEach { raw ->
            val firstPair = raw.substringBefore(';')
            val eq = firstPair.indexOf('=')
            if (eq <= 0) return@forEach
            val name = firstPair.substring(0, eq).trim()
            val value = firstPair.substring(eq + 1).trim()
            if (name.isEmpty()) return@forEach
            val domain = DOMAIN_REGEX.find(raw)?.groupValues?.get(1)?.trim()?.removePrefix(".")?.lowercase()
            val targetHost = domain?.takeIf { it.isNotEmpty() } ?: requestHost
            if (targetHost != requestHost && !(requestHost == "atrust.sdju.edu.cn" && targetHost in gatewayTargets)) {
                return@forEach
            }
            val bucket = hostCookies.getOrPut(targetHost) { LinkedHashMap() }
            val deleting = value.isEmpty() || MAX_AGE_ZERO_REGEX.containsMatchIn(raw)
            if (deleting) {
                bucket.remove(name)
            } else {
                bucket[name] = value
            }
        }
        persist()
    }

    @Synchronized
    fun cookieHeader(host: String, expected: Long = generation): String? {
        if (expected != generation || !SchoolCookieScope.current()) throw java.io.IOException("会话已失效")
        val bucket = hostCookies[host] ?: return null
        if (bucket.isEmpty()) return null
        return bucket.entries.joinToString("; ") { it.key + "=" + it.value }
    }

    /** card 域会话是否仍然有效（sdp_app_session-443 或 JSESSIONID 非空） */
    @Synchronized
    fun hasCardSession(): Boolean {
        val bucket = hostCookies["card.sdju.edu.cn"] ?: return false
        val sdp = bucket["sdp_app_session-443"]
        val jsession = bucket["JSESSIONID"]
        return !sdp.isNullOrEmpty() || !jsession.isNullOrEmpty()
    }

    /** 调试用：[(host, names)] */
    @Synchronized
    fun summary(): List<String> =
        hostCookies.map { (host, map) -> host + ": " + map.keys.joinToString(",") }

    /** Unowned legacy sessions must reauthenticate without inheriting another account's cookies. */
    @Synchronized
    internal fun prepare(expected: Long, owner: String): Boolean {
        if (generation != expected || store == null) return false
        if (store.owner != owner) {
            hostCookies.clear()
            store.cookieSnapshot = ""
            store.invalidateLogin()
        }
        return true
    }

    @Synchronized
    fun clear(onClear: () -> Unit = {}) {
        generation++
        hostCookies.clear()
        store?.cookieSnapshot = ""
        onClear()
    }

    private fun persist() {
        if (store == null) return
        val lines = ArrayList<String>()
        hostCookies.forEach { (host, map) ->
            map.forEach { (name, value) -> lines.add(host + "\t" + name + "\t" + value) }
        }
        store.cookieSnapshot = lines.joinToString("\n")
    }

    private fun load() {
        val snapshot = store?.cookieSnapshot ?: return
        if (snapshot.isBlank()) return
        snapshot.split("\n").forEach { line ->
            val parts = line.split("\t")
            if (parts.size < 3) return@forEach
            hostCookies.getOrPut(parts[0]) { LinkedHashMap() }[parts[1]] = parts[2]
        }
    }

    private companion object {
        private val gatewayTargets = setOf("card.sdju.edu.cn", "ehall.sdju.edu.cn", "mnews.sdju.edu.cn")
        private val DOMAIN_REGEX = Regex("""(?i);\s*domain\s*=([^;]+)""")
        private val MAX_AGE_ZERO_REGEX = Regex("(?i)max-age=0(?:[^0-9]|$)")
    }
}
