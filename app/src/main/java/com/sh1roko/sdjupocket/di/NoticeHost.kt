package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.contracts.notice.*
import com.sh1roko.sdjupocket.features.notice.NoticeCapabilities
import com.sh1roko.sdjupocket.features.notice.NoticeRegistration
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job

internal fun noticeRuntime(
    publicSource: () -> PublicNoticeSource,
    index: () -> NoticeIndexStore,
    campusSource: (() -> CampusNoticeSource)? = null,
) = assembleModules(buildList {
    add(NoticeRegistration.reader.module)
    add(provider(NoticeCapabilities.publicSource, publicSource))
    add(provider(NoticeCapabilities.indexStore, index))
    if (campusSource != null) add(provider(NoticeCapabilities.campusSource, campusSource))
})

/**
 * Each window has its own lifetime, including image/PDF reads from detached WebView threads.
 * All windows for this login and activation resolve the same reader, feed locks and page identities.
 */
internal class NoticeHost(
    private val binding: AccountServices<NoticeReaderService>.Binding,
) : NoticeReaderService, AutoCloseable {
    private val window = Job()

    private suspend fun <T> read(block: suspend NoticeReaderService.() -> T): T = coroutineScope {
        val request = coroutineContext.job
        val stop = window.invokeOnCompletion { request.cancel() }
        try {
            ensureActive()
            binding.read(block)
        } finally {
            stop.dispose()
            ensureActive()
        }
    }

    override suspend fun snapshot(category: NoticeCategory) = read { snapshot(category) }
    override suspend fun refresh(category: NoticeCategory, previous: NoticeList?) = read { refresh(category, previous) }
    override suspend fun article(category: NoticeCategory, item: Headline): Article {
        val article = read { article(category, item) }
        return article.copy(
            pdf = article.pdf?.guard(),
            images = article.images.mapValues { it.value.guard() },
        )
    }

    private fun NoticeResource.guard() = NoticeResource { this@NoticeHost.read { this@guard.read() } }

    override fun close() = window.cancel()
}
