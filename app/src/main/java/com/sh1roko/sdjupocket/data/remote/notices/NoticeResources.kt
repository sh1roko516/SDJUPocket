package com.sh1roko.sdjupocket.data.remote.notices

import com.sh1roko.sdjupocket.contracts.notice.NoticeBytes
import com.sh1roko.sdjupocket.contracts.notice.NoticeError
import com.sh1roko.sdjupocket.contracts.notice.NoticeResource
import com.sh1roko.sdjupocket.contracts.notice.NoticeResourceKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Bind one URL and media kind. The reader can request these bytes, never supply another URL. */
internal class NoticeResources(
    private val get: suspend (String, Int) -> Page,
    private val checkOwner: () -> Unit,
) {
    fun bind(url: String, kind: NoticeResourceKind): NoticeResource = NoticeResource {
        currentCoroutineContext().ensureActive()
        checkOwner()
        if (url.toHttpUrlOrNull()?.isNoticeUrl() != true) reject()
        val limit = when (kind) {
            NoticeResourceKind.Image -> 8 * 1024 * 1024
            NoticeResourceKind.Pdf -> 16 * 1024 * 1024
        }
        // NoticeRequests checks every redirect and enforces the limit as the body is read.
        val page = try {
            get(url, limit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Network exception messages may contain a signed URL.
            reject()
        }
        currentCoroutineContext().ensureActive()
        checkOwner()
        if (!page.url.isNoticeUrl() || page.bytes.size !in 1..limit) reject()
        val mediaType = page.type.substringBefore(';').trim().lowercase()
        val type = when (kind) {
            NoticeResourceKind.Image -> page.bytes.rasterType() ?: reject()
            NoticeResourceKind.Pdf -> if (page.bytes.matchesHeader("%PDF-")) "application/pdf" else reject()
        }
        // Some attachments are served as binary downloads. Never forward HTML or SVG to WebView.
        if (mediaType != type && mediaType != "application/octet-stream" && mediaType.isNotEmpty() &&
            !(type == "image/jpeg" && mediaType == "image/jpg")
        ) reject()
        NoticeBytes(page.bytes, type)
    }

    private fun reject(): Nothing = throw NoticeError("无法读取该通知的附件")
}

private fun ByteArray.matchesHeader(header: String, offset: Int = 0): Boolean =
    size >= offset + header.length && header.indices.all { this[offset + it] == header[it].code.toByte() }

private fun ByteArray.rasterType(): String? = when {
    matchesHeader("\u00ff\u00d8\u00ff") -> "image/jpeg"
    matchesHeader("\u0089PNG\r\n\u001a\n") -> "image/png"
    matchesHeader("GIF87a") || matchesHeader("GIF89a") -> "image/gif"
    matchesHeader("RIFF") && matchesHeader("WEBP", 8) -> "image/webp"
    matchesHeader("BM") -> "image/bmp"
    matchesHeader("ftypavif", 4) || matchesHeader("ftypavis", 4) -> "image/avif"
    else -> null
}
