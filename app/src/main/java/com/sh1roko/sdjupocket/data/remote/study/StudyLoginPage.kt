package com.sh1roko.sdjupocket.data.remote.study

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Both WebViews start at the same desktop form. Only the exact form may receive credentials. */
internal object StudyLoginPage {
    const val ORIGIN = "https://passport2.chaoxing.com"
    const val URL = "$ORIGIN/login?refer=https%3A%2F%2Fi.mooc.chaoxing.com%2Fspace%2Findex"

    enum class Kind { FORM, PORTAL, OTHER, BLOCKED }

    fun identify(raw: String?): Kind {
        val url = raw?.toHttpUrlOrNull() ?: return Kind.BLOCKED
        if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            (url.host != "chaoxing.com" && !url.host.endsWith(".chaoxing.com"))
        ) return Kind.BLOCKED
        return when {
            url.host == "passport2.chaoxing.com" && url.encodedPath == "/login" -> Kind.FORM
            url.host == "i.mooc.chaoxing.com" && url.encodedPath == "/space/index" -> Kind.PORTAL
            url.host == "i.chaoxing.com" && url.encodedPath == "/base" -> Kind.PORTAL
            else -> Kind.OTHER
        }
    }
}
