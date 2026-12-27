package com.sh1roko.sdjupocket.features.notice

import com.sh1roko.sdjupocket.contracts.notice.Article
import com.sh1roko.sdjupocket.contracts.notice.NoticeBytes
import java.net.URI

internal const val DOCUMENT_URL = "https://reader.invalid/article"
private const val PAGE_PREFIX = "https://reader.invalid/pdf/"
private val imageKey = Regex("""https://reader\.invalid/img/[0-9]+""")
private val linkKey = Regex("""https://reader\.invalid/link/[0-9]+""")

internal data class ReaderStyle(
    val text: String,
    val secondary: String,
    val link: String,
    val top: Int,
    val bottom: Int,
)

internal class PdfPreview(val pages: List<ByteArray> = emptyList(), val truncated: Boolean = false)

/** All WebView requests are local. Only a registered external link can leave via a user gesture. */
internal class NoticeDocument(private val article: Article, private val preview: PdfPreview) {
    suspend fun image(url: String): NoticeBytes? {
        if (url.startsWith(PAGE_PREFIX)) {
            val index = url.removePrefix(PAGE_PREFIX).toIntOrNull() ?: return null
            if (url != "$PAGE_PREFIX$index") return null
            return preview.pages.getOrNull(index)?.let { NoticeBytes(it, "image/jpeg") }
        }
        if (!imageKey.matches(url)) return null
        return article.images[url]?.read()
    }

    fun link(url: String, mainFrame: Boolean, gesture: Boolean): String? {
        if (!mainFrame || !gesture || !linkKey.matches(url)) return null
        val target = article.links[url] ?: return null
        val uri = runCatching { URI(target) }.getOrNull() ?: return null
        return target.takeIf {
            (uri.scheme == "https" || uri.scheme == "http") && uri.host != null && uri.userInfo == null
        }
    }

    // The host sanitizes article.body. Heading and meta are plain text, never markup.
    fun html(style: ReaderStyle): String = buildString {
        append("""<!doctype html><html lang="zh"><head>
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <meta name="referrer" content="no-referrer">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; img-src 'self'; base-uri 'none'; form-action 'none'">
            <style>
              body{margin:0;padding:${style.top}px 16px ${style.bottom}px;font:17px/1.8 sans-serif;color:${style.text};overflow-wrap:anywhere}
              h1,h2,h3,h4{font-size:1.12em;line-height:1.55;margin:1em 0 .6em}
              header{font-size:1.28em;font-weight:600;line-height:1.5}
              aside{color:${style.secondary};font-size:.82em;margin:10px 0 18px}
              p{margin:.75em 0} img{display:block;max-width:100%;height:auto;margin:10px auto}
              a{color:${style.link}} table{border-collapse:collapse;font-size:.9em}
              th,td{border:1px solid #8888;padding:5px;min-width:3em}
            </style></head><body><header>${article.heading.escaped()}</header>
            <aside>${article.meta.escaped()}</aside>""")
        if (article.pdf != null && preview.pages.isEmpty()) {
            append("<p>PDF 预览不可用，请打开附件或原文查看。</p>")
        }
        preview.pages.indices.forEach { index ->
            append("""<img alt="第${index + 1}页" src="$PAGE_PREFIX$index">""")
        }
        if (preview.truncated) append("<p>更多页面请打开 PDF 附件查看。</p>")
        append(article.body)
        append("</body></html>")
    }
}

private fun String.escaped() = replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
