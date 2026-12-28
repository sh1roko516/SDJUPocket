package com.sh1roko.sdjupocket.features.notice

import android.content.Context
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.sh1roko.sdjupocket.contracts.notice.Article
import com.sh1roko.sdjupocket.core.common.webViewComponentOrNull
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.LoadingHint
import com.sh1roko.sdjupocket.ui.component.resultEntrance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import top.yukonga.miuix.kmp.theme.MiuixTheme

private fun Color.css() = "#%06x".format(toArgb() and 0xffffff)

@Composable
internal fun NoticeReader(
    article: Article,
    open: (String) -> Unit,
    padding: PaddingValues,
    createView: (Context) -> WebView = ::ArticleView,
) {
    val colors = MiuixTheme.colorScheme
    val style = ReaderStyle(
        colors.onSurface.css(), colors.onSurfaceVariantSummary.css(), colors.primary.css(),
        // Put bar clearance inside the scrollable HTML instead of clipping the AndroidView.
        padding.calculateTopPadding().value.toInt() + 20,
        padding.calculateBottomPadding().value.toInt() + 32,
    )
    val onOpen by rememberUpdatedState(open)
    // Reset immediately on a new article, but don't redownload and rasterize PDF on theme changes.
    key(article) {
        val context = LocalContext.current
        val position = remember { ReadingPosition() }
        var simple by remember { mutableStateOf(false) }
        val attachment = article.pdf
        val preview = if (attachment == null) remember { PdfPreview() } else {
            produceState<PdfPreview?>(null, attachment) {
                value = try {
                    renderPreview(context, attachment)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    PdfPreview()
                }
            }.value
        }
        AppCard(
            Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp).resultEntrance(rise = 0.dp),
            insideMargin = PaddingValues(0.dp),
        ) {
            if (preview == null) {
                LoadingHint("正在准备 PDF 预览", Modifier.padding(padding).padding(18.dp))
                return@AppCard
            }
            if (simple) {
                SimpleNoticeReader(article, preview, padding)
                return@AppCard
            }
            key(style) {
                val client = remember {
                    ArticleClient(NoticeDocument(article, preview), style, position, { onOpen(it) }, { simple = true })
                }
                AndroidView<View>(
                    modifier = Modifier.fillMaxSize(),
                    factory = { viewContext ->
                        val web = webViewComponentOrNull { createView(viewContext) }
                        if (web == null) {
                            simple = true
                            return@AndroidView View(viewContext)
                        }
                        web.apply {
                            // Flyme can crash in GLFunctorDrawable when recorded for bar blur.
                            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                            setBackgroundColor(android.graphics.Color.TRANSPARENT)
                            settings.apply {
                                javaScriptEnabled = false
                                allowFileAccess = false
                                allowContentAccess = false
                                cacheMode = WebSettings.LOAD_NO_CACHE
                                builtInZoomControls = true
                                displayZoomControls = false
                            }
                            webViewClient = client
                            loadUrl(DOCUMENT_URL)
                        }
                    },
                    onRelease = {
                        client.close()
                        if (it is WebView) {
                            it.setOnScrollChangeListener(null)
                            if (!client.rendererGone) it.stopLoading()
                            it.destroy()
                        }
                    },
                )
            }
        }
    }
}

private class ArticleView(context: Context) : WebView(context) {
    private val range get() = computeVerticalScrollRange() - computeVerticalScrollExtent()

    fun restore(position: ReadingPosition) {
        // If the reader already started scrolling during the load, keep their new position.
        if (scrollY == 0) scrollTo(0, position.offset(range)) else position.record(scrollY, range)
        setOnScrollChangeListener { _, _, y, _, _ -> position.record(y, range) }
    }
}

/** Intercept even the top-level document. Never fall through to the system's HTTP client. */
private class ArticleClient(
    private val document: NoticeDocument,
    private val style: ReaderStyle,
    private val position: ReadingPosition,
    private val open: (String) -> Unit,
    private val fallback: () -> Unit,
) : WebViewClient() {
    private val requests = SupervisorJob()
    var rendererGone = false
        private set

    fun close() = requests.cancel()

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        // Switching to native content disposes this WebView. Never reload a failed renderer in a loop.
        rendererGone = true
        if (requests.isActive) {
            close()
            fallback()
        }
        return true
    }

    override fun onPageFinished(view: WebView, url: String) {
        if (url != DOCUMENT_URL || view !is ArticleView || !requests.isActive) return
        // The page load callback can precede the layout of the last image or PDF page.
        view.postVisualStateCallback(0L, object : WebView.VisualStateCallback() {
            override fun onComplete(requestId: Long) {
                if (requests.isActive && view.isAttachedToWindow) view.restore(position)
            }
        })
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (requests.isActive && request.method == "GET" && !request.isRedirect) {
            document.link(request.url.toString(), request.isForMainFrame, request.hasGesture())?.let(open)
        }
        return true
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
        val url = request.url.toString()
        if (!requests.isActive || request.method != "GET") return blocked()
        if (request.isForMainFrame) {
            if (url != DOCUMENT_URL) return blocked()
            return response("text/html", document.html(style).toByteArray())
        }
        // Chromium calls this on its request thread. Releasing the view cancels all suspended reads.
        val image = try {
            runBlocking(requests) { document.image(url) }
        } catch (_: Exception) {
            null
        } ?: return blocked()
        if (!requests.isActive || !image.type.startsWith("image/")) return blocked()
        return response(image.type, image.bytes)
    }

    private fun blocked() = WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), null)

    private fun response(type: String, bytes: ByteArray) = WebResourceResponse(
        type, if (type == "text/html") "utf-8" else null, 200, "OK",
        mapOf("Cache-Control" to "no-store", "X-Content-Type-Options" to "nosniff"),
        bytes.inputStream(),
    )
}
