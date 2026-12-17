package com.sh1roko.sdjupocket.data.remote.station

import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** Never use the default (学习通) WebView profile, even on older system WebViews. */
internal object StationProfiles {
    fun supported(): Boolean = runCatching {
        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
    }.getOrDefault(false)

    fun attach(web: WebView, name: String) {
        require(name.startsWith("pickup-"))
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            WebViewCompat.setProfile(web, name)
            // A loaded profile may not be removable until the next process start.
            val store = ProfileStore.getInstance()
            store.allProfileNames.filter { it.startsWith("pickup-") && it != name }.forEach {
                runCatching { store.deleteProfile(it) }
            }
        } else {
            error("WebView profiles unavailable")
        }
    }

    fun clear(name: String) {
        if (!name.startsWith("pickup-")) return
        runCatching {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return
            val store = ProfileStore.getInstance()
            store.getProfile(name)?.let {
                it.cookieManager.removeAllCookies(null)
                it.webStorage.deleteAllData()
            }
            store.deleteProfile(name)
        }
    }
}
