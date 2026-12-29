package com.sh1roko.sdjupocket.ui.screen

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup.LayoutParams
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.sh1roko.sdjupocket.core.common.webViewComponentOrNull
import com.sh1roko.sdjupocket.data.remote.IsolatedProfiles
import com.sh1roko.sdjupocket.data.remote.seat.SeatClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.ByteArrayInputStream
import java.util.UUID

private val bookingProfiles by lazy { IsolatedProfiles("booking-") }

/** A new isolated browser per form. Only the official app sees its web session and handles submission. */
internal class SeatForm(
    private val target: String,
    private val current: () -> Boolean,
    private val failure: (String) -> Unit,
) : WebViewClient() {
    companion object {
        // Each window owns a distinct form. Attaching a second one must not clear the first.
        private val mounted = mutableSetOf<String>()
        fun supported() = bookingProfiles.supported()
    }

    private val profile = "booking-" + UUID.randomUUID()
    private val handler = Handler(Looper.getMainLooper())
    private var document = 0L
    private var routed = false
    @Volatile private var disposed = false
    private fun valid() = !disposed && current()

    @SuppressLint("SetJavaScriptEnabled")
    fun open(context: Context, url: String): View {
        if (!valid()) return View(context)
        val web = webViewComponentOrNull { WebView(context) }
        if (web == null || runCatching { bookingProfiles.attach(web, profile, mounted) }.isFailure) {
            failure("请升级系统 WebView，或在浏览器中打开学校预约页")
            return web ?: View(context)
        }
        mounted.add(profile)
        // Wrap-content WebViews give the school's 100%-height root a zero-height viewport.
        web.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        web.settings.apply {
            allowFileAccess = false
            allowContentAccess = false
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
        }
        web.webViewClient = this
        web.post { if (valid()) web.loadUrl(url) }
        return web
    }

    // Android can start a pending subrequest before Compose releases the revoked browser.
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
        if (valid()) null else WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))

    private fun schoolAuth(url: okhttp3.HttpUrl): Boolean {
        return url.isHttps && url.port == 443 && url.host == "authserver.sdju.edu.cn" &&
            url.username.isEmpty() && url.password.isEmpty()
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (!valid()) return true
        val url = request.url.toString().toHttpUrlOrNull() ?: return true
        return !(SeatClient.trusted(url) || schoolAuth(url))
    }

    // Authentication can traverse the school site more than once. Retire callbacks from
    // intermediate documents, but only finish routing after the final home hash appears.
    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        document++
        handler.removeCallbacksAndMessages(null)
    }

    override fun onPageFinished(view: WebView, url: String?) {
        if (routed || !valid() || url?.toHttpUrlOrNull()?.let(SeatClient::trusted) != true) return
        handler.removeCallbacksAndMessages(null)
        awaitHome(view, ++document, 60)
    }

    private fun awaitHome(view: WebView, expected: Long, remaining: Int) {
        fun pending() = !routed && document == expected && valid() &&
            view.url?.toHttpUrlOrNull()?.let(SeatClient::trusted) == true
        if (!pending()) return
        view.evaluateJavascript("location.hash.split('?')[0] === '#/mo/home'") { ready ->
            if (!pending()) return@evaluateJavascript
            if (ready == "true") {
                routed = true
                view.loadUrl(SeatClient.HOME + "#/mo/" + target)
            } else if (remaining > 0) {
                handler.postDelayed({ awaitHome(view, expected, remaining - 1) }, 250)
            } else {
                failure("未能打开学校预约表单，请重试或使用浏览器")
            }
        }
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (valid() && request.isForMainFrame) failure("学校预约页加载失败，请检查网络后重试")
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, error: WebResourceResponse) {
        if (valid() && request.isForMainFrame) failure("学校预约页暂时不可用")
    }

    fun close(web: View) {
        if (disposed) return
        disposed = true
        handler.removeCallbacksAndMessages(null)
        mounted.remove(profile)
        if (web is WebView) {
            try {
                web.stopLoading()
                web.webViewClient = WebViewClient()
                web.destroy()
            } finally {
                bookingProfiles.clear(profile)
            }
        }
    }
}
