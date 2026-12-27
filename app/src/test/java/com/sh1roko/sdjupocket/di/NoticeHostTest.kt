package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.contracts.notice.*
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory.School
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class NoticeHostTest {
    private val row = Headline("Sample", "", "https://example.org/sample")
    private var starts = 0
    private var reads = 0
    private var active = true

    private fun host() = NoticeHost(
        publicSource = {
            starts++
            object : PublicNoticeSource {
                override suspend fun list(category: NoticeCategory, cursor: String?) = NoticeList(listOf(row), null)
                override suspend fun article(item: Headline): Article {
                    val file = NoticeResource { reads++; NoticeBytes(byteArrayOf(), "image/png") }
                    return Article("Test", "", "", file, mapOf("https://reader.invalid/img/0" to file))
                }
            }
        },
        index = {
            object : NoticeIndexStore {
                override suspend fun read(category: NoticeCategory): NoticeList? = null
                override suspend fun write(category: NoticeCategory, list: NoticeList) = Unit
            }
        },
        campusSource = null,
        checkOwner = { if (!active) throw CancellationException("account changed") },
    )

    @Test fun closeImmediatelyRevokesFilesEvenBeforeAsyncStop() = runBlocking {
        val host = host()
        assertEquals(0, starts)
        val item = host.refresh(School).list.items.single()
        val article = host.article(School, item)
        host.close()
        host.close()
        assertTrue(runCatching { article.pdf!!.read() }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching { article.images.values.single().read() }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching { host.snapshot(School) }.exceptionOrNull() is CancellationException)
        assertEquals(1, starts)
        assertEquals(0, reads)
    }

    @Test fun generationIsCheckedOnEveryAccess() = runBlocking {
        host().use { host ->
            val item = host.refresh(School).list.items.single()
            val image = host.article(School, item).images.values.single()
            image.read()
            active = false
            assertTrue(runCatching { image.read() }.exceptionOrNull() is CancellationException)
            assertTrue(runCatching { host.refresh(School) }.exceptionOrNull() is CancellationException)
            assertEquals(1, reads)
        }
    }
}
