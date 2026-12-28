package com.sh1roko.sdjupocket.data.remote.study

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.net.toUri
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.sh1roko.sdjupocket.data.local.StudyCredentials
import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import com.sh1roko.sdjupocket.data.remote.defaultCookiesOrNull
import com.sh1roko.sdjupocket.data.remote.study.StudyLoginPage.Kind
import com.sh1roko.sdjupocket.data.remote.study.StudyLoginPage.ORIGIN
import com.sh1roko.sdjupocket.data.remote.webViewComponentOrNull
import java.io.IOException
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray

internal class StudyInteractionRequired : IOException()
internal class StudyBrowserUnsupported : IOException()

internal class StudyLogin(private val context: Context) {
    private val lock = Mutex()

    suspend fun signIn(credentials: StudyCredentials, current: () -> Boolean): List<String> =
        withContext(Dispatchers.Main.immediate) {
            lock.withLock {
                if (!current()) throw CancellationException()
                val provide = {
                    if (!current()) throw CancellationException()
                    credentials
                }
                val multiProfile = webViewComponentOrNull { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }
                    ?: throw StudyBrowserUnsupported()
                if (multiProfile) {
                    StudyForm(context).run { provide() }
                } else {
                    // The default profile in this process may hold a valid manual login.
                    signInWithPrivateBrowser(context, provide)
                }
            }
        }
}

/** One official form submission per attempt. No native bridge, credential-bearing URLs or script literals. */
internal class StudyForm(private val context: Context) {
    private var rendererGone = false

    suspend fun run(provide: suspend () -> StudyCredentials): List<String> = formLock.withLock {
        if (context is StudyLoginService && !context.directoryReady) throw StudyBrowserUnsupported()
        val browser = webViewComponentOrNull { WebView(context) } ?: throw StudyBrowserUnsupported()
        var cookies: CookieManager? = null
        try {
            val manager = if (context is StudyLoginService) {
                // This service is only allowed to start a form with its own data directory.
                defaultCookiesOrNull() ?: throw StudyBrowserUnsupported()
            } else if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                WebViewCompat.setProfile(browser, "study-form")
                WebViewCompat.getProfile(browser).cookieManager
            } else throw StudyBrowserUnsupported()
            cookies = manager
            withTimeoutOrNull(25_000L) {
                manager.clearSession()
                submit(browser, provide)
                StudyWebClient.capture(manager)
            } ?: throw IOException()
        } finally {
            if (!rendererGone) browser.stopLoading()
            browser.destroy()
            // Keep the lease through the async delete, even when the request was cancelled.
            cookies?.let { manager ->
                withContext(NonCancellable) {
                    withTimeoutOrNull(2_000L) { manager.clearSession() }
                }
            }
        }
    }

    private suspend fun CookieManager.clearSession() = suspendCancellableCoroutine { continuation ->
        removeAllCookies { continuation.resume(Unit) }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun submit(web: WebView, provide: suspend () -> StudyCredentials) {
        web.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        web.settings.apply {
            javaScriptEnabled = true
            userAgentString = USER_AGENT
            allowFileAccess = false
            allowContentAccess = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        val armed = CompletableDeferred<Unit>()
        val result = CompletableDeferred<Unit>()
        var channel: WebMessagePort? = null
        var sent = false
        fun reject(error: IOException = StudyInteractionRequired()) {
            armed.completeExceptionally(error)
            result.completeExceptionally(error)
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                val page = StudyLoginPage.identify(request.url.toString())
                if (sent && page == Kind.PORTAL) {
                    result.complete(Unit)
                    return true
                }
                if (!armed.isCompleted && page == Kind.FORM) return false
                reject()
                return true
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) reject(IOException())
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                if (request.isForMainFrame) reject(IOException())
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                rendererGone = true
                reject(IOException())
                return true
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (armed.isCompleted) return
                if (StudyLoginPage.identify(url) != Kind.FORM) {
                    reject()
                    return
                }
                view.evaluateJavascript(ARM_FORM) { ready ->
                    if (armed.isCompleted) return@evaluateJavascript
                    if (ready != "true" || StudyLoginPage.identify(view.url) != Kind.FORM) {
                        reject()
                        return@evaluateJavascript
                    }
                    armed.complete(Unit)
                }
            }
        }
        try {
            web.loadUrl(StudyLoginPage.URL)
            armed.await()
            val credentials = provide()
            if (result.isCompleted) return result.await()
            if (StudyLoginPage.identify(web.url) != Kind.FORM) throw StudyInteractionRequired()
            sent = true
            // Only the transferred port carries credentials, never the window message itself.
            val (local, remote) = web.createWebMessageChannel()
            channel = local
            web.postWebMessage(WebMessage("study-login", arrayOf(remote)), ORIGIN.toUri())
            val data = JSONArray().put(credentials.account).put(credentials.password).toString()
            local.postMessage(WebMessage(data))
            while (!result.isCompleted) {
                delay(350)
                if (!result.isCompleted) {
                    web.evaluateJavascript(CHECK_ERROR) { if (it == "true") reject() }
                }
            }
            result.await()
        } finally {
            armed.cancel()
            result.cancel()
            channel?.close()
        }
    }

    private companion object {
        val formLock = Mutex()
        const val ARM_FORM = """
            (() => {
                const trusted = () => window === top && location.origin === '$ORIGIN' && location.pathname === '/login';
                const account = document.getElementById('phone'), password = document.getElementById('pwd');
                const button = document.getElementById('loginBtn');
                const ready = () => trusted() && account && account.isConnected && password && password.isConnected &&
                    password.type === 'password' && button && button.isConnected && !button.disabled &&
                    (document.getElementById('needVcode') || {}).value !== '1';
                if (!ready()) return false;
                window.addEventListener('message', function fill(e) {
                    if (!trusted() || e.data !== 'study-login' || e.ports.length !== 1) return;
                    window.removeEventListener('message', fill);
                    const port = e.ports[0];
                    port.onmessage = event => {
                        port.close();
                        if (!ready()) return;
                        const pair = JSON.parse(event.data);
                        account.value = pair[0];
                        password.value = pair[1];
                        for (const field of [account, password]) {
                            field.dispatchEvent(new Event('input', { bubbles: true }));
                            field.dispatchEvent(new Event('change', { bubbles: true }));
                        }
                        if (ready()) button.click();
                    };
                });
                return true;
            })()
        """
        private const val CHECK_ERROR = """
            ['err-txt', 'phoneMsg', 'pwdMsg'].some(id => {
                const el = document.getElementById(id);
                return !!(el && el.textContent.trim() && el.getClientRects().length);
            }) || (document.getElementById('needVcode') || {}).value === '1'
        """
    }
}
