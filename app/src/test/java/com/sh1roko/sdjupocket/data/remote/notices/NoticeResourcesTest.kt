package com.sh1roko.sdjupocket.data.remote.notices

import com.sh1roko.sdjupocket.contracts.notice.NoticeError
import com.sh1roko.sdjupocket.contracts.notice.NoticeResource
import com.sh1roko.sdjupocket.contracts.notice.NoticeResourceKind.Image
import com.sh1roko.sdjupocket.contracts.notice.NoticeResourceKind.Pdf
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeResourcesTest {
    private val url = "https://$PUBLIC/image"
    private val jpeg = byteArrayOf(-1, -40, -1, 0)
    private val pdf = "%PDF-1.7".toByteArray()

    private suspend fun rejected(handle: NoticeResource) {
        val error = runCatching { handle.read() }.exceptionOrNull()
        assertTrue(error is NoticeError)
        assertFalse(error.toString().contains(url))
    }

    @Test fun handlesAreLazyAndBindDifferentStreamBudgets() = runBlocking {
        val calls = mutableListOf<Pair<String, Int>>()
        val resources = NoticeResources({ link, limit ->
            calls += link to limit
            if (link == url) Page(link.toHttpUrl(), jpeg, "IMAGE/JPEG; charset=UTF-8")
            else Page(link.toHttpUrl(), pdf, "application/octet-stream")
        }, {})
        val image = resources.bind(url, Image)
        val file = resources.bind("$url.pdf", Pdf)
        assertTrue(calls.isEmpty())
        assertEquals("image/jpeg", image.read().type)
        assertEquals("application/pdf", file.read().type)
        assertEquals(listOf(url to 8 * 1024 * 1024, "$url.pdf" to 16 * 1024 * 1024), calls)
    }

    @Test fun resourcesRejectForeignOriginsAndNeverExposeTransportMessages() = runBlocking {
        val remote = "https://unrelated.invalid/image"
        var calls = 0
        val resources = NoticeResources({ _, _ ->
            calls++
            Page(remote.toHttpUrl(), jpeg, "image/jpeg")
        }, {})
        rejected(resources.bind(remote, Image))
        assertEquals(0, calls)
        rejected(resources.bind(url, Image))
        assertEquals(1, calls)
        rejected(NoticeResources({ _, _ -> throw IOException(url) }, {}).bind(url, Image))
    }

    @Test fun mediaMustMatchTheBodyAndTheRequestedKind() = runBlocking {
        fun source(bytes: ByteArray, type: String) = NoticeResources(
            { _, _ -> Page(url.toHttpUrl(), bytes, type) }, {},
        )
        rejected(source(pdf, "application/pdf").bind(url, Image))
        rejected(source(jpeg, "image/jpeg").bind(url, Pdf))
        rejected(source("<form>登录</form>".toByteArray(), "application/pdf").bind(url, Pdf))
        rejected(source("<svg/>".toByteArray(), "image/svg+xml").bind(url, Image))
        rejected(source(jpeg, "text/html").bind(url, Image))
        rejected(source(jpeg.copyOf(8 * 1024 * 1024 + 1), "image/jpeg").bind(url, Image))
    }

    @Test fun ownershipIsCheckedBothBeforeAndAfterIoAndCancellationSurvives() = runBlocking {
        var active = true
        var calls = 0
        val handle = NoticeResources({ _, _ ->
            calls++
            active = false
            Page(url.toHttpUrl(), jpeg, "image/jpeg")
        }, { if (!active) throw CancellationException() }).bind(url, Image)
        repeat(2) { assertTrue(runCatching { handle.read() }.exceptionOrNull() is CancellationException) }
        assertEquals(1, calls)
        val cancelled = NoticeResources({ _, _ -> throw CancellationException() }, {}).bind(url, Image)
        assertTrue(runCatching { cancelled.read() }.exceptionOrNull() is CancellationException)
    }
}
