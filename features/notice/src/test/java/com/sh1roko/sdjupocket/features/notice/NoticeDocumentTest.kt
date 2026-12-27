package com.sh1roko.sdjupocket.features.notice

import com.sh1roko.sdjupocket.contracts.notice.Article
import com.sh1roko.sdjupocket.contracts.notice.NoticeBytes
import com.sh1roko.sdjupocket.contracts.notice.NoticeResource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeDocumentTest {
    private val image = "https://reader.invalid/img/0"
    private val link = "https://reader.invalid/link/0"
    private val style = ReaderStyle("#000000", "#444444", "#112233", 56, 18)
    private val article = Article("<通知>", "A & B", "<p>正文</p>")

    @Test fun onlyRegisteredImagesAreReadAndOnlyForThisDocument() = runBlocking {
        var calls = 0
        val handle = NoticeResource {
            calls++
            NoticeBytes(byteArrayOf(1), "image/png")
        }
        val outside = "https://example.invalid/a.jpg"
        val document = NoticeDocument(
            article.copy(images = mapOf(image to handle, outside to handle)), PdfPreview(),
        )
        for (other in listOf(link, outside, "$image?x", "$image/1", "file:///image", DOCUMENT_URL)) {
            assertNull(document.image(other))
        }
        assertNull(NoticeDocument(article, PdfPreview()).image(image))
        assertEquals(0, calls)
        assertEquals("image/png", document.image(image)?.type)
        assertEquals(1, calls)
    }

    @Test fun externalLinksRequireAnExplicitMainFrameGesture() {
        val destination = "https://example.invalid/files/notice.pdf"
        fun reader(target: String) = NoticeDocument(article.copy(links = mapOf(link to target)), PdfPreview())
        val page = reader(destination)
        assertNull(page.link(link, mainFrame = false, gesture = true))
        assertNull(page.link(link, mainFrame = true, gesture = false))
        assertNull(page.link(destination, true, true))
        assertEquals(destination, page.link(link, true, true))
        assertFalse(page.html(style).contains(destination))
        for (target in listOf("javascript:void(0)", "file:///test", "https://user@example.invalid/a", "invalid")) {
            assertNull(reader(target).link(link, true, true))
        }
    }

    @Test fun invalidAttachmentKeepsReadableTextEscapedAndThemed() {
        val page = NoticeDocument(article.copy(pdf = NoticeResource { error("already read") }), PdfPreview())
        val html = page.html(style)
        listOf("&lt;通知&gt;", "A &amp; B", "PDF 预览不可用", "<p>正文</p>", "img-src 'self'").forEach {
            assertTrue(html.contains(it))
        }
        assertFalse(html.contains("<通知>"))
        val updated = page.html(style.copy(secondary = "#887766", top = 90))
        assertTrue(updated.contains("#887766"))
        assertTrue(updated.contains("90px 16px 18px"))
    }

    @Test fun previewPagesUseLocalHandlesAndDoNotEmbedEncodedCopies() = runBlocking {
        val bytes = byteArrayOf(1, 2, 3)
        val page = NoticeDocument(article, PdfPreview(listOf(bytes), truncated = true))
        val html = page.html(style)
        val key = "https://reader.invalid/pdf/0"
        assertTrue(html.contains(key))
        assertTrue(html.contains("更多页面"))
        assertFalse(html.contains("base64"))
        assertArrayEquals(bytes, page.image(key)?.bytes)
        assertNull(page.image("${key}0"))
        assertNull(page.image("https://reader.invalid/pdf/1"))
    }
}
