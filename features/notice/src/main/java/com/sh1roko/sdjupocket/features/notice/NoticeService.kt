package com.sh1roko.sdjupocket.features.notice

import com.sh1roko.sdjupocket.contracts.notice.Article
import com.sh1roko.sdjupocket.contracts.notice.CampusNoticeSource
import com.sh1roko.sdjupocket.contracts.notice.Headline
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import com.sh1roko.sdjupocket.contracts.notice.NoticeError
import com.sh1roko.sdjupocket.contracts.notice.NoticeIndexStore
import com.sh1roko.sdjupocket.contracts.notice.NoticeList
import com.sh1roko.sdjupocket.contracts.notice.NoticeListChanged
import com.sh1roko.sdjupocket.contracts.notice.NoticeReaderService
import com.sh1roko.sdjupocket.contracts.notice.NoticeRefresh
import com.sh1roko.sdjupocket.contracts.notice.NoticeResource
import com.sh1roko.sdjupocket.contracts.notice.NoticeSource
import com.sh1roko.sdjupocket.contracts.notice.PublicNoticeSource
import com.sh1roko.sdjupocket.contracts.notice.append
import java.lang.ref.WeakReference
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class NoticeService(
    private val publicSource: PublicNoticeSource,
    private val campusSource: CampusNoticeSource?,
    private val index: NoticeIndexStore,
) : NoticeReaderService {
    private val lifetime = Job()
    private class Feed {
        val lock = Mutex()
        // Each window owns its unsaved tail. A different window can still reopen the last
        // complete page. Only publishing a replacement, not reading disk, retires the tails.
        @Volatile var retained: NoticeList? = null
            private set
        private var persisted = false
        private val tails = mutableListOf<WeakReference<NoticeList>>()

        fun isSaved(page: NoticeList) = persisted && page === retained

        fun accepts(page: NoticeList) = page === retained || tails.any { it.get() === page }

        fun restore(page: NoticeList) {
            retained = page
            persisted = true
        }

        fun invalidate() {
            retained = null
            persisted = false
            tails.clear()
        }

        fun publish(previous: NoticeList?, page: NoticeList, saved: Boolean) {
            if (previous == null || page.items.size <= NoticeIndexStore.MAX_ITEMS) invalidate()
            if (page.items.size <= NoticeIndexStore.MAX_ITEMS) {
                retained = page
                persisted = saved
            } else {
                if (!persisted) retained = null
                tails.removeAll { ref -> ref.get().let { it == null || it === previous } }
                tails.add(WeakReference(page))
            }
        }
    }

    // append already copies and deduplicates the merged rows. Freeze either path before saving.
    private fun NoticeList.snapshotAfter(previous: NoticeList? = null): NoticeList {
        val merged = previous?.append(this) ?: copy(items = items.distinctBy { it.url })
        return merged.copy(items = Collections.unmodifiableList(merged.items))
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
        // Another window may be refreshing this category. A known snapshot is already immutable.
        feed.retained?.let { return@request it }
        feed.lock.withLock {
            // Reuse in-budget pages even after a write failure. A longer live result only
            // belongs to the current view. Reopening must resume at the last complete
            // saved page, never at a cursor past omitted items.
            feed.retained?.let { return@withLock it }
            try {
                val cached = index.read(category)?.takeIf { it.items.size <= NoticeIndexStore.MAX_ITEMS }
                currentCoroutineContext().ensureActive()
                cached?.snapshotAfter()?.also(feed::restore)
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
                if (!feed.accepts(previous)) throw NoticeListChanged()
                if (previous.next == null) return@withLock NoticeRefresh(previous, saved = feed.isSaved(previous))
            }
            val page = provider.list(category, previous?.next)
            currentCoroutineContext().ensureActive()
            val fresh = page.snapshotAfter(previous)
            val saved = try {
                save(category, fresh, previous).also { currentCoroutineContext().ensureActive() }
            } catch (cancelled: CancellationException) {
                // A synchronous preferences commit may already have succeeded when its caller was
                // cancelled on the way back from IO. Re-read disk before accepting an older cursor.
                feed.invalidate()
                throw cancelled
            }
            feed.publish(previous, fresh, saved)
            NoticeRefresh(fresh, saved = saved)
        }
    }

    private suspend fun save(category: NoticeCategory, fresh: NoticeList, previous: NoticeList?): Boolean {
        val snapshot = when {
            fresh.items.size <= NoticeIndexStore.MAX_ITEMS -> fresh
            // Keep the last complete page and its cursor. A truncated page cannot advertise its successor.
            previous != null -> return false
            else -> fresh.copy(items = fresh.items.take(NoticeIndexStore.MAX_ITEMS), next = null)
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
