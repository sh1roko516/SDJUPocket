package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.CardTx
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException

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

/** 流水补全的游标：只记录是否取完和连续出错的次数，下一页由已保存的条数推出来 */
data class CardHistoryCursor(val errors: Int = 0, val done: Boolean = false) {
    val isComplete: Boolean get() = done && errors < CardHistoryBackfill.ERROR_LIMIT
}

/**
 * 把历史流水一页一页补齐的算法（纯逻辑，不发请求）。
 *
 * 流水按时间倒序分页，新产生的交易只会插在最前面，所以已保存的流水始终是「从最新一笔起连续的一段」，
 * 已保存的条数就直接指出下一页在第几页，不受新交易影响，也不会漏。
 * 某一页不满、或连续几页都没有新的交易，说明历史已经取完；请求出错时保存进度，下次继续。
 */
class CardHistoryBackfill<T>(
    private val pageSize: Int,
    private val loadCursor: () -> CardHistoryCursor?,
    private val saveCursor: (CardHistoryCursor) -> Unit,
    private val fetchPage: suspend (Int) -> List<T>,
    /** 保存这一页并返回新写入的条数 */
    private val store: suspend (List<T>) -> Int,
) {
    enum class Outcome { COMPLETE, FAILED, LIMIT }

    /**
     * 从已保存的 [storedRows] 条之后继续取。
     * 返回 [Outcome.LIMIT] 表示这一轮取满了 [maxPages] 页还没完，进度已保存。
     */
    suspend fun run(storedRows: Int, maxPages: Int = Int.MAX_VALUE): Outcome {
        var cursor = loadCursor() ?: CardHistoryCursor().also { saveCursor(it) }
        // Older versions marked three consecutive failures as complete. Resume those
        // cursors while preserving genuinely completed histories.
        if (cursor.done && !cursor.isComplete) {
            cursor = CardHistoryCursor()
            saveCursor(cursor)
        }
        if (cursor.done) return Outcome.COMPLETE
        var page = storedRows.coerceAtLeast(0) / pageSize + 1
        var idle = 0
        repeat(maxPages.coerceAtLeast(1)) {
            val items = try {
                fetchPage(page)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                val errors = (cursor.errors.coerceIn(0, ERROR_LIMIT - 1) + 1)
                saveCursor(CardHistoryCursor(errors = errors))
                return Outcome.FAILED
            }
            // Any successful request clears the failure marker before completion is saved.
            cursor = CardHistoryCursor()
            val inserted = if (items.isEmpty()) 0 else store(items)
            if (items.size < pageSize) {
                saveCursor(cursor.copy(done = true))
                return Outcome.COMPLETE
            }
            idle = if (inserted == 0) idle + 1 else 0
            if (idle >= IDLE_PAGE_LIMIT) {
                saveCursor(cursor.copy(done = true))
                return Outcome.COMPLETE
            }
            cursor = CardHistoryCursor()
            saveCursor(cursor)
            page++
        }
        return Outcome.LIMIT
    }

    companion object {
        const val IDLE_PAGE_LIMIT = 3
        const val ERROR_LIMIT = 3
    }
}
