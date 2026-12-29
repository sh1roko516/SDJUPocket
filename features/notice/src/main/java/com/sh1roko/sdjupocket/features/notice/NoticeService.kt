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
import kotlinx.coroutines.isActive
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
        val origin = Headline.Origin()
        // Each window owns its unsaved tail. A different window can still reopen the last
        // complete page. Only publishing a replacement, not reading disk, retires the tails.
        @Volatile var retained: NoticeList? = null
            private set
        private var durable: NoticeList? = null
        private var interrupted: NoticeList? = null
        private val tails = mutableListOf<WeakReference<NoticeList>>()

        fun isSaved(page: NoticeList) = page === durable

        fun accepts(page: NoticeList) = page === retained || tails.any { it.get() === page }

        // IO cancellation may happen on either side of the commit. On the next active
        // request compare the stored data before accepting any existing cursor.
        val needsRecheck get() = interrupted != null

        fun interruptWrite() {
            if (durable == null) {
                invalidate() // No known disk version against which to verify the write.
            } else {
                interrupted = retained
                retained = null
            }
        }

        fun restore(page: NoticeList?) {
            if (needsRecheck) {
                if (page != null && page == durable) {
                    retained = interrupted
                    interrupted = null
                    return
                }
                invalidate()
            }
            retained = page
            durable = page
        }

        private fun invalidate() {
            retained = null
            interrupted = null
            durable = null
            tails.clear()
        }

        fun publish(previous: NoticeList?, page: NoticeList, saved: Boolean) {
            if (previous == null || saved) invalidate()
            if (page.items.size <= NoticeIndexStore.MAX_ITEMS) {
                retained = page
                if (saved) durable = page
            } else {
                if (previous === retained) retained = durable
                tails.removeAll { ref -> ref.get().let { it == null || it === previous } }
                tails.add(WeakReference(page))
            }
        }
    }

    // Stamp only the incoming rows. Existing rows keep working during same-source background
    // updates. Even identical DTOs reused by two providers must yield independent handles.
    private fun Feed.publishable(batch: NoticeList, previous: NoticeList? = null): NoticeList {
        val bound = batch.copy(items = batch.items.map(origin::publish))
        val merged = previous?.append(bound) ?: bound.copy(items = bound.items.distinctBy { it.url })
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
            if (feed.retained == null) restore(category, feed)
            feed.retained
        }
    }

    /** Called only under the category lock. Never turn cancelled reads into cache misses. */
    private suspend fun restore(category: NoticeCategory, feed: Feed) {
        val page = try {
            index.read(category)?.takeIf { it.items.size <= NoticeIndexStore.MAX_ITEMS }?.let { feed.publishable(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null // A corrupt or unavailable cache must not prevent a fresh request.
        }
        currentCoroutineContext().ensureActive()
        feed.restore(page)
    }

    override suspend fun refresh(category: NoticeCategory, previous: NoticeList?): NoticeRefresh = request {
        val feed = feeds.getValue(category)
        feed.lock.withLock {
            val provider = source(category)
            if (feed.needsRecheck) restore(category, feed)
            if (previous != null) {
                if (!feed.accepts(previous)) throw NoticeListChanged()
                if (previous.next == null) return@withLock NoticeRefresh(previous, saved = feed.isSaved(previous))
            }
            val page = provider.list(category, previous?.next)
            currentCoroutineContext().ensureActive()
            val fresh = feed.publishable(page, previous)
            val saved = save(category, feed, fresh, previous)
            feed.publish(previous, fresh, saved)
            NoticeRefresh(fresh, saved = saved)
        }
    }

    private suspend fun save(
        category: NoticeCategory,
        feed: Feed,
        fresh: NoticeList,
        previous: NoticeList?,
    ): Boolean {
        val caller = currentCoroutineContext()
        caller.ensureActive()
        val snapshot = when {
            fresh.items.size <= NoticeIndexStore.MAX_ITEMS -> fresh
            // Keep the last complete page and its cursor. A truncated page cannot advertise its successor.
            previous != null -> return false
            else -> fresh.copy(items = fresh.items.take(NoticeIndexStore.MAX_ITEMS), next = null)
        }
        return try {
            index.write(category, snapshot)
            caller.ensureActive()
            snapshot === fresh
        } catch (failure: Exception) {
            if (failure is CancellationException || !caller.isActive) {
                feed.interruptWrite()
                throw failure
            }
            false
        }
    }

    override suspend fun article(category: NoticeCategory, item: Headline): Article = request {
        if (!feeds.getValue(category).origin.owns(item)) throw NoticeError("通知来源已变化，请返回列表重新打开")
        val article = source(category).article(item)
        article.copy(
            pdf = article.pdf?.bound(),
            images = article.images.mapValues { (_, image) -> image.bound() },
        )
    }

    private fun NoticeResource.bound() = NoticeResource { request { this@bound.read() } }
}
