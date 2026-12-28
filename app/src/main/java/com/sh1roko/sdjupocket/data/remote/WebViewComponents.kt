package com.sh1roko.sdjupocket.data.remote

import android.webkit.CookieManager
import com.sh1roko.sdjupocket.core.common.webViewComponentOrNull

internal fun defaultCookiesOrNull(): CookieManager? = webViewComponentOrNull { CookieManager.getInstance() }
