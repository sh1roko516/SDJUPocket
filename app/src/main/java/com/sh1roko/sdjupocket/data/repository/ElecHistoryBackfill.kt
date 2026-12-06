package com.sh1roko.sdjupocket.data.repository

import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CancellationException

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
 * 连续遇到 [EMPTY_MONTH_LIMIT] 个空月或早于 [MONTH_LIMIT] 个月前，就视为结束。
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
        // Older versions treated repeated request errors as completion. Resume
        // those cursors, while leaving genuinely completed histories untouched.
        if (cursor.done && cursor.errors >= ERROR_LIMIT) {
            cursor = cursor.copy(errors = 0, done = false)
            saveCursor(cursor)
        }
        if (cursor.done) return Outcome.COMPLETE
        val floor = YearMonth.from(today()).minusMonths(MONTH_LIMIT)
        while (true) {
            val month = cursor.nextMonth
            if (month < floor) {
                saveCursor(cursor.copy(done = true))
                return Outcome.COMPLETE
            }
            val points = try {
                fetchMonth(month)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                val errors = cursor.errors.coerceIn(0, ERROR_LIMIT - 1) + 1
                saveCursor(cursor.copy(errors = errors, done = false))
                return Outcome.FAILED
            }
            if (points.isNotEmpty()) onMonth(month, points)
            val emptyStreak = if (points.isEmpty()) cursor.emptyStreak + 1 else 0
            cursor = ElecHistoryCursor(
                nextMonth = month.minusMonths(1),
                emptyStreak = emptyStreak,
                done = emptyStreak >= EMPTY_MONTH_LIMIT,
            )
            saveCursor(cursor)
            if (cursor.done) return Outcome.COMPLETE
        }
    }

    companion object {
        const val RECENT_MONTHS = 3L
        const val MONTH_LIMIT = 72L
        const val EMPTY_MONTH_LIMIT = 4
        const val ERROR_LIMIT = 3
    }
}
