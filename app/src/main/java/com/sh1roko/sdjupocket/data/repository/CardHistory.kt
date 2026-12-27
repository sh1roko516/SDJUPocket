package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.CardTx
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 流水的时间范围 */
enum class CardRange(val label: String) {
    ThisWeek("本周"),
    LastWeek("上周"),
    ThisMonth("本月"),
    LastMonth("上月"),
    All("全部"),
    ;

    /** 包含首尾两天的日期范围，一周从周一起算；[All] 没有范围，返回 null */
    fun resolve(today: LocalDate): DateRange? = when (this) {
        ThisWeek -> DateRange(today.with(DayOfWeek.MONDAY), today)
        LastWeek -> DateRange(today.with(DayOfWeek.MONDAY).minusWeeks(1), today.with(DayOfWeek.SUNDAY).minusWeeks(1))
        ThisMonth -> DateRange(today.withDayOfMonth(1), today)
        LastMonth -> DateRange(today.withDayOfMonth(1).minusMonths(1), today.withDayOfMonth(1).minusDays(1))
        All -> null
    }
}

data class DateRange(val start: LocalDate, val end: LocalDate) {
    /** 流水时间形如 yyyy-MM-dd HH:mm，按字符串比较即可 */
    val fromTime: String get() = start.toString() + " 00:00"
    val toTime: String get() = end.toString() + " 23:59"

    val title: String
        get() {
            val sameYear = start.year == end.year
            return start.format(if (sameYear) DAY_FORMAT else DAY_WITH_YEAR_FORMAT) + " - " +
                end.format(DAY_FORMAT)
        }
}

private val DAY_FORMAT = DateTimeFormatter.ofPattern("M/d", Locale.ROOT)
private val DAY_WITH_YEAR_FORMAT = DateTimeFormatter.ofPattern("yyyy/M/d", Locale.ROOT)

/** 消费：金额记正数；充值记负数，不算进支出 */
fun CardTx.isSpend(): Boolean = type != "充值" && amount > 0

fun CardTx.isRecharge(): Boolean = type == "充值"

/** 一批流水的合计 */
data class CardTotals(
    val spend: Double = 0.0,
    /** 充值金额合计（正数） */
    val recharge: Double = 0.0,
    val count: Int = 0,
)

fun List<CardTx>.totals(): CardTotals = CardTotals(
    spend = asSequence().filter { it.isSpend() }.sumOf { it.amount },
    recharge = asSequence().filter { it.isRecharge() }.sumOf { -it.amount },
    count = size,
)

/** 同一天的流水。列表按时间倒序，同一天的记录是连续的。 */
data class CardDay(val date: String, val rows: List<CardTx>) {
    val spend: Double get() = rows.sumOf { if (it.isSpend()) it.amount else 0.0 }
}

fun List<CardTx>.groupByDay(): List<CardDay> {
    val byDate = LinkedHashMap<String, MutableList<CardTx>>()
    for (tx in this) byDate.getOrPut(tx.time.take(10)) { ArrayList() } += tx
    return byDate.map { (date, rows) -> CardDay(date, rows) }
}

/** Preserve completed days when a transaction page splits a calendar day in two. */
internal fun List<CardDay>.appendTransactions(rows: List<CardTx>): List<CardDay> {
    if (rows.isEmpty()) return this
    val added = rows.groupByDay()
    val boundary = lastOrNull() ?: return added
    if (boundary.date != added.first().date) return this + added
    return buildList(size + added.size - 1) {
        addAll(this@appendTransactions.subList(0, this@appendTransactions.lastIndex))
        add(CardDay(boundary.date, boundary.rows + added.first().rows))
        addAll(added.subList(1, added.size))
    }
}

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
