package com.sh1roko.sdjupocket.adapters.taobao

import java.net.URI

/** Only these top-level documents can supply structured pickup data. */
enum class StationPage(val path: String) {
    Identity("/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/identity-code"),
    Pending("/wow/z/uniapp/1100333/last-mile-fe/m-end-school-tab/home"),
    Add("/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/school-search-ssr");

    val url: String get() = "https://pages-fast.m.taobao.com$path" +
        if (this == Add) "?from=XY&openFrom=emptyPackage" else ""

    fun matches(url: String): Boolean {
        val uri = secureUri(url) ?: return false
        if (uri.host.lowercase() !in hosts) return false
        return uri.rawPath == path || (this == Add && uri.rawPath == path.removeSuffix("-ssr"))
    }

    companion object {
        private val hosts = setOf("pages-fast.m.taobao.com", "pages.m.taobao.com")
        private val authPath = Regex("/(login|punish|verify|baxia)([./_-]|$)")
        private val waybill = Regex("[A-Za-z0-9][A-Za-z0-9_-]{5,49}")
        private val loginHosts = setOf(
            "login.m.taobao.com", "login.taobao.com", "passport.taobao.com", "login.tmall.com",
            "aq.taobao.com", "sec.taobao.com", "h5.m.taobao.com", "passport.alibaba.com",
            "login.m.tmall.com", "login.alibaba.com", "g.alicdn.com", "verify.taobao.com",
        )

        private fun secureUri(url: String) = runCatching { URI(url) }.getOrNull()?.takeIf {
            it.scheme.equals("https", true) && it.host != null &&
                it.rawUserInfo == null && (it.port == -1 || it.port == 443)
        }

        fun isAuth(url: String): Boolean {
            val uri = secureUri(url) ?: return false
            val host = uri.host.lowercase()
            if (host in loginHosts && host != "h5.m.taobao.com" && host != "g.alicdn.com") return true
            return (host in hosts || host in loginHosts || host == "h5api.m.taobao.com") &&
                authPath.containsMatchIn(uri.path.lowercase())
        }

        fun validWaybill(value: String) = waybill.matches(value)
    }
}
