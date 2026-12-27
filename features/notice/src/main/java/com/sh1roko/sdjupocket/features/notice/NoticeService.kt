package com.sh1roko.sdjupocket.features.notice

import com.sh1roko.sdjupocket.contracts.notice.Article
import com.sh1roko.sdjupocket.contracts.notice.CampusNoticeSource
import com.sh1roko.sdjupocket.contracts.notice.Headline
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import com.sh1roko.sdjupocket.contracts.notice.NoticeError
import com.sh1roko.sdjupocket.contracts.notice.NoticeIndexStore
import com.sh1roko.sdjupocket.contracts.notice.NoticeList
import com.sh1roko.sdjupocket.contracts.notice.NoticeReaderService
import com.sh1roko.sdjupocket.contracts.notice.NoticeRefresh
import com.sh1roko.sdjupocket.contracts.notice.NoticeResource
import com.sh1roko.sdjupocket.contracts.notice.NoticeSource
import com.sh1roko.sdjupocket.contracts.notice.PublicNoticeSource
import com.sh1roko.sdjupocket.contracts.notice.append
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val MAX_CACHED_ITEMS = 500

internal class NoticeService(
    private val publicSource: PublicNoticeSource,
    private val campusSource: CampusNoticeSource?,
    private val index: NoticeIndexStore,
) : NoticeReaderService {
    private val lifetime = Job()
    private class Feed {
        val lock = Mutex()
        var latest: NoticeList? = null

        fun publish(list: NoticeList): NoticeList {
            // Never retain a provider-owned mutable list or accept caller-supplied pages.
            val snapshot = list.copy(items = Collections.unmodifiableList(list.items.distinctBy { it.url }))
            latest = snapshot
            return snapshot
        }
    }

    private val feeds = NoticeCategory.entries.associateWith { Feed() }

    fun close() = lifetime.cancel()

    // Keep the caller's structured cancellation. Account shutdown also cancels detached reader callbacks.
    private suspend fun <T> request(block: suspend () -> T): T = coroutineScope {
        val call = coroutineContext.job
        val link = lifetime.invokeOnCompletion { call.cancel() }
        try {
            ensureActive()
            block().also { ensureActive() }
        } catch (failure: Exception) {
            // A cancelled transport can finish with an I/O error instead of a cancellation exception.
            ensureActive()
            throw failure
        } finally {
            link.dispose()
        }
    }

    private fun source(category: NoticeCategory): NoticeSource = when (category) {
        NoticeCategory.School, NoticeCategory.Week -> publicSource
        NoticeCategory.Campus -> campusSource ?: throw NoticeError("校内通知暂不可用，请在学校网页查看")
    }

    override suspend fun snapshot(category: NoticeCategory): NoticeList? = request {
        val feed = feeds.getValue(category)
        feed.lock.withLock {
            try {
                val cached = index.read(category)?.takeIf { it.items.size <= MAX_CACHED_ITEMS }
                currentCoroutineContext().ensureActive()
                cached?.let(feed::publish)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A corrupt or unavailable cache must not block the subsequent refresh.
                null
            }
        }
    }

    override suspend fun refresh(category: NoticeCategory, previous: NoticeList?): NoticeRefresh = request {
        val feed = feeds.getValue(category)
        feed.lock.withLock {
            val provider = source(category)
            if (previous != null) {
                if (previous !== feed.latest) throw NoticeError("列表已更新，请重新刷新")
                if (previous.next == null) return@withLock NoticeRefresh(previous)
            }
            val page = provider.list(category, previous?.next)
            currentCoroutineContext().ensureActive()
            val fresh = previous?.append(page) ?: page.copy(items = page.items.distinctBy { it.url })
            val saved = save(category, fresh, previous)
            currentCoroutineContext().ensureActive()
            NoticeRefresh(feed.publish(fresh), saved = saved)
        }
    }

    private suspend fun save(category: NoticeCategory, fresh: NoticeList, previous: NoticeList?): Boolean {
        val snapshot = when {
            fresh.items.size <= MAX_CACHED_ITEMS -> fresh
            // Keep the last complete page and its cursor. A truncated page cannot advertise its successor.
            previous != null -> return false
            else -> fresh.copy(items = fresh.items.take(MAX_CACHED_ITEMS), next = null)
        }
        currentCoroutineContext().ensureActive()
        return try {
            index.write(category, snapshot)
            snapshot === fresh
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun article(category: NoticeCategory, item: Headline): Article = request {
        val article = source(category).article(item)
        article.copy(
            pdf = article.pdf?.bound(),
            images = article.images.mapValues { (_, image) -> image.bound() },
        )
    }

    private fun NoticeResource.bound() = NoticeResource { request { this@bound.read() } }
}
