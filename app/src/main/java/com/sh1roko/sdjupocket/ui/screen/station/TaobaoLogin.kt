package com.sh1roko.sdjupocket.ui.screen.station

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.sh1roko.sdjupocket.core.common.webViewComponentOrNull
import com.sh1roko.sdjupocket.data.remote.station.StationPage
import com.sh1roko.sdjupocket.data.remote.station.StationProfiles

@SuppressLint("SetJavaScriptEnabled")
internal fun WebView.configureStation(profile: String): Boolean {
    if (runCatching { StationProfiles.attach(this, profile) }.isFailure) return false
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    settings.cacheMode = WebSettings.LOAD_NO_CACHE
    settings.useWideViewPort = true
    settings.loadWithOverviewMode = true
    webChromeClient = object : WebChromeClient() {
        override fun onConsoleMessage(message: android.webkit.ConsoleMessage) = true
    }
    return true
}

internal fun releaseBrowser(view: View) {
    if (view !is WebView) return
    view.stopLoading()
    view.webViewClient = WebViewClient()
    view.webChromeClient = null
    view.destroy()
}

internal open class StationClient(private val fail: () -> Unit) : WebViewClient() {
    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (request.isForMainFrame) fail()
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        fail()
        return true
    }
}

// Authentication is entirely interactive. No script or native bridge runs in this browser.
@Composable
internal fun TaobaoLogin(
    profile: String,
    modifier: Modifier,
    onReturn: () -> Unit,
    onFailure: () -> Unit,
) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            val browser = webViewComponentOrNull { WebView(context) }
            if (browser == null) {
                onFailure()
                return@AndroidView View(context)
            }
            browser.apply {
                if (configureStation(profile)) {
                    webViewClient = object : StationClient(onFailure) {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            if (!request.isForMainFrame) return request.url.scheme != "https"
                            val url = request.url.toString()
                            return !StationPage.isAuth(url) && !StationPage.Identity.matches(url)
                        }

                        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                            if (StationPage.Identity.matches(url)) onReturn()
                            else if (!StationPage.isAuth(url)) onFailure()
                        }
                    }
                    loadUrl("https://login.m.taobao.com/login.htm?redirectURL=" + Uri.encode(StationPage.Identity.url))
                } else onFailure()
            }
        },
        onRelease = ::releaseBrowser,
    )
}
