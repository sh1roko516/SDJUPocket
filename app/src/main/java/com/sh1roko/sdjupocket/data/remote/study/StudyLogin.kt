package com.sh1roko.sdjupocket.data.remote.study

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.net.toUri
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.sh1roko.sdjupocket.data.local.StudyCredentials
import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import java.io.IOException
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray

internal class StudyInteractionRequired : IOException()
internal class StudyBrowserUnsupported : IOException()

/** One official form submission per attempt. No native bridge, credential-bearing URLs or script literals. */
internal class StudyLogin(private val context: Context) {
    private val lock = Mutex()

    suspend fun signIn(credentials: StudyCredentials, current: () -> Boolean): List<String> =
        withContext(Dispatchers.Main.immediate) {
            lock.withLock {
                val browser = WebView(context)
                var cookies: CookieManager? = null
                try {
                    val manager = if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                        WebViewCompat.setProfile(browser, "study-form")
                        WebViewCompat.getProfile(browser).cookieManager
                    } else throw StudyBrowserUnsupported()
                    cookies = manager
                    withTimeoutOrNull(25_000L) {
                        suspendCancellableCoroutine { continuation ->
                            manager.removeAllCookies { continuation.resume(Unit) }
                        }
                        submit(browser, credentials, current)
                        StudyWebClient.capture(manager)
                    } ?: throw IOException()
                } finally {
                    browser.stopLoading()
                    browser.destroy()
                    cookies?.removeAllCookies(null)
                }
            }
        }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun submit(web: WebView, credentials: StudyCredentials, current: () -> Boolean) {
        web.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        web.settings.apply {
            javaScriptEnabled = true
            userAgentString = USER_AGENT
            allowFileAccess = false
            allowContentAccess = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        val result = CompletableDeferred<Unit>()
        var channel: WebMessagePort? = null
        var sent = false
        fun reject() = result.completeExceptionally(StudyInteractionRequired())
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                val uri = request.url
                if (sent && uri.isPortal()) {
                    result.complete(Unit)
                    return true
                }
                if (!sent && uri.isForm()) return false
                reject()
                return true
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) result.completeExceptionally(IOException())
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (result.isCompleted || sent) return
                if (!url.toUri().isForm()) {
                    reject()
                    return
                }
                view.evaluateJavascript(ARM_FORM) { ready ->
                    if (result.isCompleted || sent) return@evaluateJavascript
                    if (ready != "true" || !current() || !view.url.orEmpty().toUri().isForm()) {
                        reject()
                        return@evaluateJavascript
                    }
                    sent = true
                    // Only the transferred port carries credentials, never the window message itself.
                    try {
                        val (local, remote) = view.createWebMessageChannel()
                        channel = local
                        view.postWebMessage(WebMessage("study-login", arrayOf(remote)), ORIGIN.toUri())
                        val data = JSONArray().put(credentials.account).put(credentials.password).toString()
                        local.postMessage(WebMessage(data))
                    } catch (_: RuntimeException) {
                        reject()
                    }
                }
            }
        }
        try {
            web.loadUrl(LOGIN)
            while (!result.isCompleted) {
                delay(350)
                if (sent && !result.isCompleted) {
                    web.evaluateJavascript(CHECK_ERROR) { if (it == "true") reject() }
                }
            }
            result.await()
        } finally {
            result.cancel()
            channel?.close()
        }
    }

    private fun Uri.isForm() = scheme == "https" && authority == "passport2.chaoxing.com" && path == "/login"
    private fun Uri.isPortal() = scheme == "https" && (
        (authority == "i.mooc.chaoxing.com" && path == "/space/index") ||
            (authority == "i.chaoxing.com" && path == "/base")
        )

    private companion object {
        private const val ORIGIN = "https://passport2.chaoxing.com"
        const val LOGIN = "$ORIGIN/login?refer=https%3A%2F%2Fi.mooc.chaoxing.com%2Fspace%2Findex"
        const val ARM_FORM = """
            (() => {
                const trusted = () => window === top && location.origin === '$ORIGIN' && location.pathname === '/login';
                const account = document.getElementById('phone'), password = document.getElementById('pwd');
                const button = document.getElementById('loginBtn');
                if (!trusted() || !account || !password || password.type !== 'password' || !button ||
                    button.disabled || document.getElementById('needVcode')?.value === '1') return false;
                window.addEventListener('message', function fill(e) {
                    if (!trusted() || e.data !== 'study-login' || e.ports.length !== 1) return;
                    window.removeEventListener('message', fill);
                    const port = e.ports[0];
                    port.onmessage = event => {
                        port.close();
                        if (!trusted()) return;
                        const pair = JSON.parse(event.data);
                        account.value = pair[0];
                        password.value = pair[1];
                        for (const field of [account, password]) {
                            field.dispatchEvent(new Event('input', { bubbles: true }));
                            field.dispatchEvent(new Event('change', { bubbles: true }));
                        }
                        button.click();
                    };
                });
                return true;
            })()
        """
        private const val CHECK_ERROR = """
            ['err-txt', 'phoneMsg', 'pwdMsg'].some(id => {
                const el = document.getElementById(id);
                return !!(el && el.textContent.trim() && el.getClientRects().length);
            }) || document.getElementById('needVcode')?.value === '1'
        """
    }
}
