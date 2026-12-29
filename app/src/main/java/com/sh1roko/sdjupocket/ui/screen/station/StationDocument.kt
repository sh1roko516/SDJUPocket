package com.sh1roko.sdjupocket.ui.screen.station

import android.graphics.Bitmap
import android.view.MotionEvent
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.sh1roko.sdjupocket.core.common.webViewComponentOrNull
import com.sh1roko.sdjupocket.data.remote.station.StationPage
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.Builtin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume

private suspend fun WebView.project(script: String): String? = suspendCancellableCoroutine { continuation ->
    evaluateJavascript(script) { if (continuation.isActive) continuation.resume(it) }
}

internal enum class StationUse(val module: Builtin) {
    Account(Builtin.Host), Summary(Builtin.Station), Page(Builtin.StationView),
}

/** A short-lived renderer for one exact document. Authentication redirects are rejected. */
@Composable
internal fun StationDocument(
    page: StationPage,
    profile: String,
    modifier: Modifier,
    use: StationUse = StationUse.Page,
    waybill: String = "",
    onVerification: () -> Unit = {},
    onResult: (PickupResult) -> Unit,
) {
    val deliver by rememberUpdatedState(onResult)
    val verify by rememberUpdatedState(onVerification)
    var browser by remember { mutableStateOf<WebView?>(null) }
    var ready by remember { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(false) }
    var awaitingSubmitCallback by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<PickupResult?>(null) }
    val session = ServiceLocator.sessionStore
    val account = session.stationAccounts.collectAsState().value
    val current = remember(use, profile, page) {
        val generation = session.generation
        val modules = ServiceLocator.modules
        val activation = modules.current.activation(use.module)
        val matches = when (use) {
            StationUse.Account -> !account.linked && page == StationPage.Identity
            StationUse.Summary -> account.linked && page == StationPage.Pending
            StationUse.Page -> account.linked
        }
        val allowed = {
            matches && profile == account.profile && session.stationAccounts.value === account &&
                session.generation == generation && modules.current.let {
                    it.enabled(use.module) && it.activation(use.module) === activation
                }
        }
        allowed
    }
    if (!current()) return
    val lifecycleOwner = LocalLifecycleOwner.current
    AndroidView(
        modifier = if (verifying) modifier else modifier.alpha(0f).clearAndSetSemantics { },
        factory = { context ->
            // Only an explicit recipient verification may receive touch input.
            val web = webViewComponentOrNull {
                object : WebView(context) {
                    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
                        isEnabled && super.dispatchTouchEvent(event)
                }
            }
            if (web == null) {
                failure = PickupResult.Error("系统 WebView 不可用，请启用或更新后重试")
                return@AndroidView View(context)
            }
            web.apply {
                if (configureStation(profile)) {
                    browser = this
                    webViewClient = object : StationClient({ failure = loadError }) {
                        private fun reject(url: String): Boolean {
                            if (page.matches(url)) return false
                            failure = if (StationPage.isAuth(url)) PickupResult.LoginRequired else parseError
                            return true
                        }
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            if (!request.isForMainFrame) return request.url.scheme != "https"
                            return reject(request.url.toString())
                        }

                        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                            ready = false
                            if (reject(url)) view.stopLoading()
                        }

                        override fun onPageFinished(view: WebView, url: String) {
                            ready = page.matches(url) && page.matches(view.url.orEmpty())
                        }

                        override fun onPageCommitVisible(view: WebView, url: String) {
                            ready = page.matches(url) && page.matches(view.url.orEmpty())
                        }
                    }
                    if (page == StationPage.Pending) {
                        // The standalone school home can stall at its loading skeleton.
                        // Host it once in a same-origin frame, as in the embedded H5 flow.
                        val host = """
                            <!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
                            <meta name="referrer" content="no-referrer">
                            <iframe id="pickup-pending" style="position:fixed;inset:0;width:100%;height:100%;border:0"
                                    src="${page.url}"></iframe>
                            <script>
                              (function () {
                                var frame = document.getElementById("pickup-pending");
                                frame.addEventListener("load", function () {
                                  var cross = false;
                                  try { cross = !frame.contentDocument || !frame.contentWindow; } catch (e) { cross = true; }
                                  document.documentElement.dataset.pickupFrame = cross ? "cross-origin" : "same-origin";
                                });
                              })();
                            </script>
                        """.trimIndent()
                        loadDataWithBaseURL(page.url, host, "text/html", "UTF-8", page.url)
                    } else {
                        loadUrl(page.url)
                    }
                } else failure = PickupResult.Error("无法隔离淘宝会话，请更新 Android 系统 WebView")
            }
        },
        update = { view ->
            view.isFocusable = verifying
            view.isFocusableInTouchMode = verifying
            view.importantForAccessibility = if (verifying) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            view.isEnabled = verifying
        },
        onRelease = ::releaseBrowser,
    )

    LaunchedEffect(browser, failure) {
        failure?.let {
            // Once a parcel submission was sent, losing the session or page must not be
            // reported as a plain login/parse failure; the add may already have succeeded.
            val uncertain = (submitted || awaitingSubmitCallback) && (it is PickupResult.Error || it is PickupResult.LoginRequired)
            if (current()) {
                deliver(if (uncertain) PickupResult.Unconfirmed else it)
            }
            return@LaunchedEffect
        }
        val view = browser ?: return@LaunchedEffect
        val assets = view.context.assets
        val extractor = withContext(Dispatchers.IO) {
            assets.open("station.js").bufferedReader().use { it.readText() }
        }
        var phase = "start"
        var polls = 0
        var documentPolls = 0
        val scripts = mutableMapOf<String, String>()
        // Pause sampling and timeouts while the app is in the background; resume the
        // same page and phase when the activity is visible again.
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (current()) {
                // Pausing can cancel the callback after the page already handled the click.
                if (awaitingSubmitCallback) {
                    deliver(PickupResult.Unconfirmed)
                    break
                }
                if (!verifying && ++polls > 55) {
                    deliver(if (submitted) PickupResult.Unconfirmed else if (ready) parseError else loadError)
                    break
                }
                delay(if (verifying) 750 else 400)
                if (!current()) break
                if (!ready || !page.matches(view.url.orEmpty())) continue
                // Allow one retry via the official refresh control when the code is slow to appear.
                documentPolls++
                val action = when {
                    page == StationPage.Identity && documentPolls == 6 -> "refresh"
                    page == StationPage.Pending && documentPolls >= 5 -> "lookup"
                    else -> phase
                }
                val script = scripts.getOrPut(action) {
                    "$extractor(${JSONObject.quote(page.path)},${JSONObject.quote(waybill)},'$action')"
                }
                if (!current()) break
                awaitingSubmitCallback = page == StationPage.Add && action == "filled"
                val raw = withTimeoutOrNull(3000) { view.project(script) }
                if (!ready || !page.matches(view.url.orEmpty()) || !current()) continue
                // WebView can return "null" after a script exception, even after a click.
                // Only an explicit no-click response is safe to retry.
                if (raw == null || raw == "null") continue
                val fields = withContext(Dispatchers.Default) { runCatching { JSONObject(raw) }.getOrNull() } ?: continue
                if (!ready || !page.matches(view.url.orEmpty()) || !current()) continue
                when (val kind = fields.optString("kind")) {
                    "selecting", "filled" -> phase = kind
                    "waitingForSubmit" -> awaitingSubmitCallback = false
                    "submitted" -> {
                        submitted = true
                        awaitingSubmitCallback = false
                        phase = kind
                    }
                    "verify" -> if (page == StationPage.Add && !verifying) {
                        verifying = true
                        verify()
                    }
                    else -> {
                        val result = withContext(Dispatchers.Default) { decodePickup(page, fields) }
                        if (!current()) break
                        if (!ready || !page.matches(view.url.orEmpty())) continue
                        deliver(result.afterSubmission(submitted))
                        break
                    }
                }
            }
        }
    }
}
