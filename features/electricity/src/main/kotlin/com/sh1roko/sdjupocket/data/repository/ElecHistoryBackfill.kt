package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.ElectricityHistory
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 用电历史补全的游标：[nextMonth] 是下一个要取的月份。 */
data class ElecHistoryCursor(
    val nextMonth: YearMonth,
    val emptyStreak: Int = 0,
    val errors: Int = 0,
    val done: Boolean = false,
)

/**
 * 逐月向前补全用电历史的算法（纯逻辑，不发请求）。
 *
 * 每次拉取都会带上最近 [recentMonths] 个月，所以补全从再往前一个月开始；
 * 一直补到 2026 年 9 月，空月跳过并继续。
 * 进度在每一步之后保存，令牌过期或进程被杀后，下一次有令牌时从断点继续。
 */
class ElecHistoryBackfill<T>(
    private val today: () -> LocalDate,
    private val loadCursor: () -> ElecHistoryCursor?,
    private val saveCursor: (ElecHistoryCursor) -> Unit,
    private val fetchMonth: suspend (YearMonth) -> List<T>,
) {
    enum class Outcome { COMPLETE, FAILED }

    /**
     * 一直取到历史用完或请求出错；每取到一个有数据的月份就回调一次 [onMonth]。
     * 返回 [Outcome.FAILED] 表示这一轮因请求失败停下（进度已保存），下次从断点继续。
     */
    suspend fun run(recentMonths: Long = RECENT_MONTHS, onMonth: suspend (YearMonth, List<T>) -> Unit): Outcome {
        var cursor = loadCursor()
            ?: ElecHistoryCursor(nextMonth = YearMonth.from(today()).minusMonths(recentMonths))
                .also { saveCursor(it) }
        // Older versions could mark a cursor completed before reaching the start month.
        if (cursor.done && cursor.nextMonth >= ElectricityHistory.firstMonth) {
            cursor = cursor.copy(errors = 0, done = false)
            saveCursor(cursor)
        }
        if (cursor.done) return Outcome.COMPLETE
        while (cursor.nextMonth >= ElectricityHistory.firstMonth) {
            currentCoroutineContext().ensureActive()
            val month = cursor.nextMonth
            val points = try {
                fetchMonth(month)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                val errors = cursor.errors.coerceIn(0, ERROR_LIMIT - 1) + 1
                saveCursor(cursor.copy(errors = errors, done = false))
                return Outcome.FAILED
            }
            currentCoroutineContext().ensureActive()
            if (points.isNotEmpty()) onMonth(month, points)
            currentCoroutineContext().ensureActive()
            val nextMonth = month.minusMonths(1)
            cursor = ElecHistoryCursor(nextMonth = nextMonth, done = nextMonth < ElectricityHistory.firstMonth)
            saveCursor(cursor)
            if (cursor.done) return Outcome.COMPLETE
        }
        saveCursor(cursor.copy(done = true))
        return Outcome.COMPLETE
    }

    companion object {
        const val RECENT_MONTHS = ElectricityHistory.recentMonths
        const val ERROR_LIMIT = 3
    }
}
