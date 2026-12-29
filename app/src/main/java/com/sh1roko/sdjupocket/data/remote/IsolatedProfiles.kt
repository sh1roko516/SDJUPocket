package com.sh1roko.sdjupocket.data.remote

import com.sh1roko.sdjupocket.core.common.webViewComponentOrNull
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** Never use the default (学习通) WebView profile, even on older system WebViews. */
internal class IsolatedProfiles(private val prefix: String) {

    // A profile used by a still-mounted WebView may only become removable after disposal.
    private val RETRY_DELAYS_MS = longArrayOf(400L, 1_200L, 2_500L, 5_000L)
    private val main = Handler(Looper.getMainLooper())

    fun supported(): Boolean = webViewComponentOrNull {
        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
    } == true

    fun attach(web: WebView, name: String, inUse: Set<String> = emptySet()) {
        require(name.startsWith(prefix))
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            WebViewCompat.setProfile(web, name)
            // Old profiles are removed with retries; a loaded profile may outlive this call.
            ProfileStore.getInstance().allProfileNames
                .filter { it.startsWith(prefix) && it != name && it !in inUse }
                .forEach(::clear)
        } else {
            error("WebView profiles unavailable")
        }
    }

    /** Clears one profile from any thread; retries until a previously loaded profile can be deleted. */
    fun clear(name: String) {
        if (!name.startsWith(prefix)) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { clear(name) }
            return
        }
        clearNow(name, attempt = 0)
    }

    /** Removes every matching profile, including stale ones from a previous account or crash. */
    fun clearAll() {
        // The feature probe itself can fail if Android lists a broken WebView provider.
        val names = webViewComponentOrNull {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return
            ProfileStore.getInstance().allProfileNames
        } ?: return
        names.filter { it.startsWith(prefix) }.forEach(::clear)
    }

    private fun clearNow(name: String, attempt: Int) {
        if (!name.startsWith(prefix)) return
        val deleted = try {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return
            val store = ProfileStore.getInstance()
            store.getProfile(name)?.let {
                it.cookieManager.removeAllCookies(null)
                it.webStorage.deleteAllData()
            }
            !store.allProfileNames.contains(name) || store.deleteProfile(name)
        } catch (_: Throwable) {
            false
        }
        if (!deleted && attempt < RETRY_DELAYS_MS.size) {
            main.postDelayed({ clearNow(name, attempt + 1) }, RETRY_DELAYS_MS[attempt])
        }
    }
}
