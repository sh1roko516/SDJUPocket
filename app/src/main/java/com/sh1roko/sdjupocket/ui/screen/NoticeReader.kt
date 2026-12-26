package com.sh1roko.sdjupocket.ui.screen

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import com.sh1roko.sdjupocket.data.remote.notices.Article
import com.sh1roko.sdjupocket.data.remote.notices.NoticeWeb
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.LoadingHint
import com.sh1roko.sdjupocket.ui.component.resultEntrance
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Entities
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private fun Color.css() = "#%06x".format(toArgb() and 0xffffff)

@Composable
internal fun NoticeReader(article: Article, web: NoticeWeb, open: (String) -> Unit, padding: PaddingValues) {
    val dir = LocalContext.current.cacheDir
    val colors = MiuixTheme.colorScheme
    // Put bar clearance inside the scrollable HTML instead of clipping the AndroidView.
    val top = padding.calculateTopPadding().value.toInt() + 20
    val bottom = padding.calculateBottomPadding().value.toInt() + 32
    val document by produceState<String?>(null, article, colors.onSurface, colors.primary, top, bottom) {
        val text = colors.onSurface.css()
        val secondary = colors.onSurfaceVariantSummary.css()
        val link = colors.primary.css()
        val preview = if (article.pdf == null) "" else try {
            withContext(Dispatchers.IO) { pdfPreview(dir, web.get(article.pdf, 16 * 1024 * 1024).bytes) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            "<p>PDF 预览不可用，请打开附件或原文查看。</p>"
        }
        value = """<!doctype html><html lang="zh"><head>
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; img-src data: https:">
            <style>
              body{margin:0;padding:${top}px 16px ${bottom}px;font:17px/1.8 sans-serif;color:$text;overflow-wrap:anywhere}
              h1,h2,h3,h4{font-size:1.12em;line-height:1.55;margin:1em 0 .6em}
              header{font-size:1.28em;font-weight:600;line-height:1.5}
              aside{color:$secondary;font-size:.82em;margin:10px 0 18px}
              p{margin:.75em 0} img{display:block;max-width:100%;height:auto;margin:10px auto}
              a{color:$link} table{border-collapse:collapse;font-size:.9em}
              th,td{border:1px solid #8888;padding:5px;min-width:3em}
            </style></head><body><header>${Entities.escape(article.heading)}</header>
            <aside>${Entities.escape(article.meta)}</aside>$preview${article.body}</body></html>"""
    }
    AppCard(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp).resultEntrance(rise = 0.dp), insideMargin = PaddingValues(0.dp)) {
        val html = document
        if (html == null) {
            LoadingHint("正在准备 PDF 预览", Modifier.padding(padding).padding(18.dp))
            return@AppCard
        }
        key(html) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        // Flyme can crash in GLFunctorDrawable when the card is recorded for bar blur.
                        setLayerType(android.view.View.LAYER_TYPE_SOFTWARE, null)
                        setBackgroundColor(android.graphics.Color.TRANSPARENT)
                        settings.apply {
                            javaScriptEnabled = false
                            allowFileAccess = false
                            allowContentAccess = false
                            cacheMode = WebSettings.LOAD_NO_CACHE
                            builtInZoomControls = true
                            displayZoomControls = false
                        }
                        webViewClient = ArticleClient(web, open)
                        loadDataWithBaseURL("https://reader.invalid/", html, "text/html", "utf-8", null)
                    }
                },
                onRelease = { it.stopLoading(); it.destroy() },
            )
        }
    }
}

/** Only display cleaned HTML. Fetch school images via the same account-scoped client. */
private class ArticleClient(val web: NoticeWeb, val open: (String) -> Unit) : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val target = request.url.toString().toHttpUrlOrNull()
        if (request.isForMainFrame && target != null) open(target.toString())
        return true
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        // Chromium also reports the in-memory document and embedded page images as data: requests.
        if (request.url.scheme == "data" || request.url.host == "reader.invalid") return null
        val blocked = WebResourceResponse("text/plain", "utf-8", byteArrayOf().inputStream())
        if (request.isForMainFrame || request.method != "GET") return blocked
        return try {
            val image = runBlocking { web.get(request.url.toString(), 8 * 1024 * 1024) }
            val mime = image.type.substringBefore(';')
            if (!mime.startsWith("image/")) blocked else WebResourceResponse(mime, null, image.bytes.inputStream())
        } catch (_: Exception) {
            blocked
        }
    }
}

// Weekly schedules are often entirely inside the embedded PDF. Keep a bounded, zoomable preview.
private fun pdfPreview(dir: File, bytes: ByteArray): String {
    val file = File.createTempFile("notice-", ".pdf", dir)
    try {
        file.writeBytes(bytes)
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { pdf ->
                return buildString {
                    for (i in 0 until pdf.pageCount) {
                        if (i >= 12 || length > 6 * 1024 * 1024) {
                            append("<p>更多页面请打开 PDF 附件查看。</p>")
                            break
                        }
                        pdf.openPage(i).use { page ->
                            val ratio = 1800f / maxOf(page.width, page.height)
                            val bitmap = createBitmap((page.width * ratio).toInt().coerceAtLeast(1),
                                (page.height * ratio).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                            try {
                                bitmap.eraseColor(android.graphics.Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val buffer = ByteArrayOutputStream()
                                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, buffer)
                                append("<img alt='第").append(i + 1).append("页' src='data:image/jpeg;base64,")
                                append(android.util.Base64.encodeToString(buffer.toByteArray(), android.util.Base64.NO_WRAP))
                                append("'>")
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    }
                }
            }
        }
    } finally {
        file.delete()
    }
}
