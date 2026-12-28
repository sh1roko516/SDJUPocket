package com.sh1roko.sdjupocket.data.remote

import android.webkit.CookieManager
import kotlinx.coroutines.CancellationException

/** Some images advertise a WebView package even when the system cannot construct its provider.
 * Only guard component creation. A failure later in the login must keep its original meaning. */
internal inline fun <T> webViewComponentOrNull(create: () -> T): T? = try {
    create()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: RuntimeException) {
    null
} catch (_: LinkageError) {
    null
}

internal fun defaultCookiesOrNull(): CookieManager? = webViewComponentOrNull { CookieManager.getInstance() }
