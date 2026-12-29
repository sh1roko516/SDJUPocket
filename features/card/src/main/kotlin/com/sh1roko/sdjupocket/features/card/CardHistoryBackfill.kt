package com.sh1roko.sdjupocket.features.card

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** nextPage 之前的整页已经核对过，数据库总行数可能包含尚未接上的旧流水。 */
data class CardHistoryCursor(val errors: Int = 0, val done: Boolean = false, val nextPage: Int = 1) {
    val isComplete: Boolean get() = done && errors < CardHistoryBackfill.ERROR_LIMIT

    fun afterRefresh(received: Int, inserted: Int, pageSize: Int): CardHistoryCursor {
        if (pageSize <= 0 || received == 0) return this
        val firstUnchecked = received / pageSize + 1
        // 全是新流水时，最新两页与旧记录之间可能有缺口。部分重叠时保守地重读交界页。
        if (inserted == received) return CardHistoryCursor(nextPage = firstUnchecked)
        if (isComplete) return this
        return copy(nextPage = maxOf(firstUnchecked, nextPage + inserted / pageSize))
    }
}

/**
 * 把历史流水一页一页补齐的算法（纯逻辑，不发请求）。
 *
 * 每一页写入成功后才推进游标。已有数据可能不连续，因此整页重复入库也要继续向后核对。
 */
class CardHistoryBackfill<T>(
    private val pageSize: Int,
    private val loadCursor: () -> CardHistoryCursor?,
    private val saveCursor: (CardHistoryCursor) -> Unit,
    private val fetchPage: suspend (Int) -> List<T>,
    /** 保存这一页并返回新写入的条数 */
    private val store: suspend (List<T>) -> Int,
) {
    enum class Outcome { COMPLETE, FAILED, LIMIT, STALLED }

    /**
     * 从最后一次确认的页码继续取。
     * 返回 [Outcome.LIMIT] 表示这一轮取满了 [maxPages] 页还没完，进度已保存。
     */
    suspend fun run(maxPages: Int = Int.MAX_VALUE): Outcome {
        val context = currentCoroutineContext()
        context.ensureActive()
        var cursor = loadCursor() ?: CardHistoryCursor().also { saveCursor(it) }
        // Older versions marked three consecutive failures as complete. Resume those
        // cursors while preserving genuinely completed histories.
        if (cursor.done && !cursor.isComplete) {
            cursor = cursor.copy(done = false, errors = 0)
            saveCursor(cursor)
        }
        if (cursor.done) return Outcome.COMPLETE
        var previous: List<T>? = null
        var samePageCount = 0
        repeat(maxPages.coerceAtLeast(1)) {
            context.ensureActive()
            val items = try {
                fetchPage(cursor.nextPage)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                context.ensureActive()
                val errors = (cursor.errors.coerceIn(0, ERROR_LIMIT - 1) + 1)
                saveCursor(cursor.copy(errors = errors))
                return Outcome.FAILED
            }
            context.ensureActive()
            val inserted = if (items.isEmpty()) 0 else store(items)
            context.ensureActive()
            if (items.size < pageSize) {
                saveCursor(CardHistoryCursor(done = true))
                return Outcome.COMPLETE
            }
            // 服务端忽略页码反复返回同一页时暂停，保留可重试状态。
            samePageCount = if (items == previous && inserted == 0) samePageCount + 1 else 1
            if (samePageCount >= IDLE_PAGE_LIMIT) {
                saveCursor(cursor.copy(nextPage = cursor.nextPage - samePageCount + 1))
                return Outcome.STALLED
            }
            previous = items
            cursor = CardHistoryCursor(nextPage = cursor.nextPage + 1)
            saveCursor(cursor)
        }
        return Outcome.LIMIT
    }

    companion object {
        const val IDLE_PAGE_LIMIT = 3
        const val ERROR_LIMIT = 3
    }
}
