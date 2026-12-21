package com.sh1roko.sdjupocket.ui.screen

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup.LayoutParams
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.sh1roko.sdjupocket.data.remote.IsolatedProfiles
import com.sh1roko.sdjupocket.data.remote.seat.SeatClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.UUID

private val bookingProfiles by lazy { IsolatedProfiles("booking-") }

/** A new isolated browser per form. Only the official app sees its web session and handles submission. */
internal class SeatForm(private val target: String, private val failure: (String) -> Unit) : WebViewClient() {
    private val profile = "booking-" + UUID.randomUUID()
    private val handler = Handler(Looper.getMainLooper())
    private var started = false
    private var disposed = false

    @SuppressLint("SetJavaScriptEnabled")
    fun open(web: WebView, url: String) {
        if (runCatching { bookingProfiles.attach(web, profile) }.isFailure) {
            failure("请升级系统 WebView，或在浏览器中打开学校预约页")
            return
        }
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
        web.post { if (!disposed) web.loadUrl(url) }
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url.toString().toHttpUrlOrNull() ?: return true
        return !(SeatClient.trusted(url) || (url.isHttps && url.port == 443 && url.host == "authserver.sdju.edu.cn"))
    }

    // Vue replaces the hash during CAS login without a new document or history callback.
    // Observe only the landing route. Stop before the user starts interacting with the form.
    override fun onPageFinished(view: WebView, url: String?) {
        if (started || url?.toHttpUrlOrNull()?.let(SeatClient::trusted) != true) return
        started = true
        awaitHome(view, 60)
    }

    private fun awaitHome(view: WebView, remaining: Int) {
        if (disposed || view.url?.toHttpUrlOrNull()?.let(SeatClient::trusted) != true) return
        view.evaluateJavascript("location.hash.split('?')[0] === '#/mo/home'") { ready ->
            if (disposed) return@evaluateJavascript
            if (ready == "true") {
                view.loadUrl(SeatClient.HOME + "#/mo/" + target)
            } else if (remaining > 0) {
                handler.postDelayed({ awaitHome(view, remaining - 1) }, 250)
            }
        }
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (!disposed && request.isForMainFrame) failure("学校预约页加载失败，请检查网络后重试")
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, error: WebResourceResponse) {
        if (!disposed && request.isForMainFrame) failure("学校预约页暂时不可用")
    }

    fun close(web: WebView) {
        disposed = true
        handler.removeCallbacksAndMessages(null)
        web.stopLoading()
        web.webViewClient = WebViewClient()
        web.destroy()
        bookingProfiles.clear(profile)
    }
}
