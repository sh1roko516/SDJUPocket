package com.sh1roko.sdjupocket.features.notice

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import com.sh1roko.sdjupocket.contracts.notice.NoticeResource
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val MAX_PAGES = 12
private const val MAX_PREVIEW_BYTES = 6 * 1024 * 1024

/** Weekly notices can be PDF-only. Keep JPEGs in memory without duplicating them in the HTML. */
internal suspend fun renderPreview(context: Context, resource: NoticeResource): PdfPreview = withContext(Dispatchers.IO) {
    val attachment = resource.read()
    require(attachment.type == "application/pdf")
    ensureActive()
    val file = File.createTempFile("notice-", ".pdf", context.cacheDir)
    try {
        file.writeBytes(attachment.bytes)
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            // PdfRenderer needs a seekable descriptor, but no longer needs a named copy on disk.
            file.delete()
            PdfRenderer(descriptor).use { pdf ->
                val pages = mutableListOf<ByteArray>()
                var remaining = MAX_PREVIEW_BYTES
                for (index in 0 until minOf(MAX_PAGES, pdf.pageCount)) {
                    ensureActive()
                    val jpeg = pdf.openPage(index).use { page ->
                        require(page.width > 0 && page.height > 0)
                        val ratio = 1800f / maxOf(page.width, page.height)
                        val bitmap = createBitmap(
                            (page.width * ratio).toInt().coerceAtLeast(1),
                            (page.height * ratio).toInt().coerceAtLeast(1),
                            Bitmap.Config.ARGB_8888,
                        )
                        try {
                            bitmap.eraseColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            ensureActive()
                            val output = ByteArrayOutputStream()
                            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output))
                            if (output.size() <= remaining) output.toByteArray() else null
                        } finally {
                            bitmap.recycle()
                        }
                    } ?: break
                    pages.add(jpeg)
                    remaining -= jpeg.size
                }
                PdfPreview(pages, truncated = pages.isNotEmpty() && pages.size < pdf.pageCount)
            }
        }
    } finally {
        file.delete()
    }
}
