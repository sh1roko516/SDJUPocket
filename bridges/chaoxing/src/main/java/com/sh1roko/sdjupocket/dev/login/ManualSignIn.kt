package com.sh1roko.sdjupocket.dev.login

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.sh1roko.sdjupocket.adapters.chaoxing.StudyEndpoint
import com.sh1roko.sdjupocket.core.common.webViewComponentOrNull
import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import com.sh1roko.sdjupocket.data.remote.study.StudyLoginPage
import com.sh1roko.sdjupocket.data.remote.study.StudyLoginPage.Kind
import com.sh1roko.sdjupocket.data.remote.study.StudyWebClient
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun ManualSignIn(onCancel: () -> Unit, onVerify: (List<String>) -> Unit) {
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(
            securePolicy = SecureFlagPolicy.SecureOn, dismissOnClickOutside = false,
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
        ),
    ) {
        var attempt by remember { mutableStateOf(ManualPage()) }
        val verify by rememberUpdatedState(onVerify)
        val page = attempt
        val browser = page.browser
        if (browser != null) LaunchedEffect(page, browser) {
            page.run(browser) { cookies ->
                if (isActive && attempt === page) verify(cookies)
            }
        }
        InkScaffold(
            title = "学习通登录", onBack = onCancel,
            actions = {
                if (page.error != null) TopBarAction("重试") { attempt = ManualPage() }
                else TopBarAction("验证登录", enabled = page.ready, onClick = page::capture)
            },
        ) { insets ->
            Column(Modifier.fillMaxSize().padding(insets).imePadding()) {
                val issue = page.error
                if (issue != null) {
                    SettingsRow(issue)
                } else key(page) {
                    if (page.missing) SettingsRow("尚未检测到登录状态，请在网页中完成登录后再验证。")
                    AndroidView(factory = page::create, modifier = Modifier.fillMaxSize(), onRelease = page::release)
                }
            }
        }
    }
}

private const val UNAVAILABLE = "无法启动系统网页组件，请启用或更新 Android 系统 WebView 后重试。"
private const val FAILED = "学习通登录页加载失败，请检查网络后重试。"

// One manual browser at a time, including the asynchronous cleanup on cancel or rotation.
// The shared password form always uses a separate profile or a separate private process.
private val manualLease = Mutex()

private class ManualPage : WebViewClient() {
    var browser by mutableStateOf<WebView?>(null)
    var ready by mutableStateOf(false)
    var missing by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    private var gone = false
    private val result = CompletableDeferred<List<String>>()
    private val released = CompletableDeferred<Unit>()
    private val candidate = LearningLogin.webCandidate()
    private lateinit var cookies: CookieManager
    private lateinit var storage: WebStorage

    @SuppressLint("SetJavaScriptEnabled")
    fun create(context: Context): View {
        val web = webViewComponentOrNull { WebView(context) }
        if (web == null) {
            error = UNAVAILABLE
            return View(context)
        }
        val configured = webViewComponentOrNull {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                WebViewCompat.setProfile(web, "learning-manual")
                val profile = WebViewCompat.getProfile(web)
                cookies = profile.cookieManager
                storage = profile.webStorage
            } else {
                // On old WebViews the Dev host reserves the default profile for this dialog.
                cookies = CookieManager.getInstance()
                storage = WebStorage.getInstance()
            }
            web.isSaveEnabled = false
            web.isSaveFromParentEnabled = false
            web.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            web.settings.apply {
                userAgentString = USER_AGENT
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                cacheMode = WebSettings.LOAD_NO_CACHE
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                useWideViewPort = true
                loadWithOverviewMode = true
                builtInZoomControls = true
                displayZoomControls = false
            }
            web.webViewClient = this
        }
        if (configured == null) error = UNAVAILABLE else browser = web
        return web
    }

    suspend fun run(web: WebView, verify: (List<String>) -> Unit) {
        if (browser !== web || gone) return
        // A previous window may still be clearing its profile during rotation.
        if (!manualLease.tryLock()) {
            error = "已有网页登录窗口，请关闭后重试。"
            return
        }
        try {
            if (!clearSession()) {
                error = UNAVAILABLE
                return
            }
            if (browser !== web || gone) return
            web.loadUrl(StudyLoginPage.URL)
            verify(result.await())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = FAILED
        } finally {
            ready = false
            try {
                // Do not let a still-running document repopulate cookies after cleanup.
                withContext(NonCancellable) {
                    released.await()
                    clearSession()
                }
            } finally {
                manualLease.unlock()
            }
        }
    }

    private suspend fun clearSession(): Boolean = try {
        storage.deleteAllData()
        withTimeoutOrNull(2_000L) {
            suspendCancellableCoroutine<Boolean> { continuation ->
                cookies.removeAllCookies { continuation.resume(true) }
            }
        } == true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }

    fun capture() {
        if (!ready || error != null || result.isCompleted || StudyLoginPage.identify(browser?.url) == Kind.BLOCKED) return
        val values = webViewComponentOrNull { StudyWebClient.capture(cookies) }
        if (values == null) error = FAILED
        else if (values[StudyWebClient.slots.indexOf(StudyEndpoint.COURSES)].isBlank()) missing = true
        else candidate(values)?.let(result::complete) ?: run { error = "学习通账号已变更，请重新登录。" }
    }

    fun release(view: View) {
        browser = null
        result.cancel()
        try {
            if (view is WebView) {
                if (!gone) view.stopLoading()
                view.destroy()
            }
        } finally {
            released.complete(Unit)
        }
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
        request.isForMainFrame && StudyLoginPage.identify(request.url.toString()) == Kind.BLOCKED

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        if (view !== browser) return
        missing = false
        ready = false
        if (StudyLoginPage.identify(url) == Kind.BLOCKED) {
            view.stopLoading()
            error = FAILED
        }
    }

    override fun onPageFinished(view: WebView, url: String) {
        if (view !== browser || gone || error != null || result.isCompleted) return
        val page = StudyLoginPage.identify(url)
        if (page == Kind.BLOCKED || page != StudyLoginPage.identify(view.url)) return
        ready = true
        if (page == Kind.FORM) view.evaluateJavascript(MOBILE_LAYOUT, null)
        if (page == Kind.PORTAL) capture()
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (view === browser && request.isForMainFrame) this.error = FAILED
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
        if (view === browser && request.isForMainFrame) error = FAILED
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        gone = true
        error = "网页进程已关闭，请重试。"
        return true
    }
}

// The desktop form centers a fixed-height panel. Let it scroll and stack the QR code on narrow screens.
private const val MOBILE_LAYOUT = """
    (() => {
        if (window !== top || location.origin !== '${StudyLoginPage.ORIGIN}' || location.pathname !== '/login') return;
        if (document.getElementById('sdju-login-layout')) return;
        const viewport = document.querySelector('meta[name="viewport"]') || document.createElement('meta');
        viewport.name = 'viewport';
        viewport.content = 'width=device-width, initial-scale=1';
        if (!viewport.isConnected) document.head.appendChild(viewport);
        const style = document.createElement('style');
        style.id = 'sdju-login-layout';
        style.textContent = `
            .lg-container { height:auto !important; min-height:100%; display:flow-root; }
            .lg-container .main { position:relative !important; transform:none !important; inset:auto !important;
                width:calc(100% - 32px); margin:20px auto !important; }
            .lg-container .default-login-min { max-width:540px; }
            .lg-container .default-login, .lg-container .lg-notice { max-width:100%; }
            .lg-container .lg-notice, .lg-container .filingBox { position:static !important; }
            @media (max-width:940px) {
                .lg-container .main { max-width:540px; }
                .lg-container .default-login, .lg-container .default-login .left, .lg-container .main-def-w,
                .lg-container .default-login .right { width:100%; height:auto; float:none; box-sizing:border-box; }
                .lg-container .default-login .left, .lg-container .main-def-w { padding:28px 16px; }
                .lg-container .main form, .lg-container .main .lg-item, .lg-container .main .btns-box,
                .lg-container .main input, .lg-container .main .err-txt, .lg-container .main .btn-big-blue {
                    box-sizing:border-box; max-width:100%;
                }
                .lg-container .main .item-tel .ipt-focus { width:calc(100% - 112px); padding:0 12px; }
                .lg-container .main .tipsCon { min-width:0; width:200px; max-width:calc(100vw - 156px); }
                .lg-container .default-login .right { position:static; padding:20px 16px; border-left:0; }
                .lg-container .default-login .ecode-box { width:fit-content; margin-inline:auto; }
            }
        `;
        document.head.appendChild(style);
    })()
"""
