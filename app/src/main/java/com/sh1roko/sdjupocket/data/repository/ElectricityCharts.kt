package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.ElectricityHistory
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 柱状图时间档位 */
enum class BarRange(val label: String) {
    Day("日"),
    Week("周"),
    Month("月"),
}

/** 余额折线时间档位；[days] 为 null 表示全部历史 */
enum class BalanceRange(val label: String, val days: Int?) {
    D7("7天", 7),
    D30("30天", 30),
    D90("90天", 90),
    D180("180天", 180),
    D365("1年", 365),
    ALL("全部", null),
}

data class TrendPoint(
    val label: String,
    val value: Float,
    /** 这个时段里有数据的天数和总天数；两者不等表示数据不全 */
    val coveredDays: Int,
    val totalDays: Int,
    /** 点按时展示的时段说明，例如「10/19 - 10/25 · 缺 1 天数据」 */
    val detail: String,
) {
    val partial: Boolean get() = coveredDays < totalDays
}

/** 趋势图当前显示的时间段 */
data class TrendWindow(
    val points: List<TrendPoint> = emptyList(),
    val title: String = "",
    /** 更早还有数据，可以再往前翻 */
    val canGoEarlier: Boolean = false,
)

/** 日历当前显示的月份 */
data class HeatmapWindow(
    val year: Int,
    val month: Int,
    val values: Map<Int, Double> = emptyMap(),
    val canGoEarlier: Boolean = false,
)

/**
 * 用电图表的数据整理（纯计算）：全部历史按「往前翻了几段」切成固定长度的窗口。
 * 一个时段里有几天缺数据时仍然画出这个时段并标出缺的天数，不整段丢弃。
 */
object ElectricityCharts {
    const val DAYS_PER_WINDOW = 14
    const val WEEKS_PER_WINDOW = 8
    const val MONTHS_PER_WINDOW = 6

    private val DAY_FORMAT = DateTimeFormatter.ofPattern("M/d", Locale.ROOT)
    private val DAY_WITH_YEAR_FORMAT = DateTimeFormatter.ofPattern("yyyy/M/d", Locale.ROOT)
    private val MONTH_FORMAT = DateTimeFormatter.ofPattern("M月", Locale.ROOT)
    private val MONTH_WITH_YEAR_FORMAT = DateTimeFormatter.ofPattern("yyyy年M月", Locale.ROOT)

    /** [offset] 是往前翻了几段，0 表示最近一段；[earliest] 是最早一条有用电量的日期 */
    fun trend(
        usageByDate: Map<String, Double>,
        range: BarRange,
        offset: Int,
        today: LocalDate,
        earliest: String,
    ): TrendWindow {
        if (today < ElectricityHistory.firstDate) return TrendWindow()
        val back = offset.coerceAtLeast(0).toLong()
        return when (range) {
            BarRange.Day -> days(usageByDate, today.minusDays(back * DAYS_PER_WINDOW), today, earliest)
            BarRange.Week -> weeks(usageByDate, today.with(DayOfWeek.MONDAY).minusWeeks(back), today, earliest)
            BarRange.Month -> months(usageByDate, YearMonth.from(today).minusMonths(back), today, earliest)
        }
    }

    /** [offset] 是往前翻了几个月，0 表示当月 */
    fun heatmap(usageByDate: Map<String, Double>, offset: Int, today: LocalDate, earliest: String): HeatmapWindow {
        val month = maxOf(
            YearMonth.from(today).minusMonths(offset.coerceAtLeast(0).toLong()),
            ElectricityHistory.firstMonth,
        )
        val last = minOf(month.atEndOfMonth(), today)
        val values = buildMap {
            if (last >= month.atDay(1)) {
                for (day in 1..last.dayOfMonth) {
                    usageByDate[month.atDay(day).toString()]?.let { put(day, it) }
                }
            }
        }
        return HeatmapWindow(
            year = month.year,
            month = month.monthValue,
            values = values,
            canGoEarlier = earliest.isNotEmpty() && month > ElectricityHistory.firstMonth &&
                YearMonth.parse(earliest.take(7)) < month,
        )
    }

    fun balance(series: List<BalanceSnapshot>, range: BalanceRange, today: LocalDate): List<BalanceSnapshot> {
        val start = range.days?.let { today.minusDays(it - 1L) } ?: ElectricityHistory.firstDate
        if (today < ElectricityHistory.firstDate || series.isEmpty()) return emptyList()
        // A room has one reading per date, ordered by the database.
        fun lowerBound(date: LocalDate): Int {
            val index = series.binarySearchBy(date.toString()) { it.date }
            return if (index >= 0) index else -index - 1
        }
        return series.subList(lowerBound(maxOf(start, ElectricityHistory.firstDate)), lowerBound(today.plusDays(1)))
    }

    private fun days(usage: Map<String, Double>, end: LocalDate, today: LocalDate, earliest: String): TrendWindow {
        val start = maxOf(end.minusDays((DAYS_PER_WINDOW - 1).toLong()), ElectricityHistory.firstDate)
        if (end < start) return TrendWindow()
        val length = (end.toEpochDay() - start.toEpochDay() + 1).toInt()
        val points = (0 until length).mapNotNull { index ->
            val date = start.plusDays(index.toLong())
            val value = usage[date.toString()] ?: return@mapNotNull null
            val label = date.format(if (date.year != today.year) DAY_WITH_YEAR_FORMAT else DAY_FORMAT)
            TrendPoint(label, value.toFloat(), 1, 1, label)
        }
        return TrendWindow(points, rangeLabel(start, end, today), hasEarlier(earliest, start))
    }

    private fun weeks(usage: Map<String, Double>, endMonday: LocalDate, today: LocalDate, earliest: String): TrendWindow {
        val end = minOf(endMonday.plusDays(6), today)
        if (end < ElectricityHistory.firstDate) return TrendWindow()
        // 从最早的一周排到最近的一周，和柱状图从左到右的方向一致
        val points = (WEEKS_PER_WINDOW - 1 downTo 0).mapNotNull { index ->
            val monday = endMonday.minusWeeks(index.toLong())
            val start = maxOf(monday, ElectricityHistory.firstDate)
            // 起始日之前与今天之后的日期都不算缺数据。
            val last = minOf(monday.plusDays(6), today)
            val days = (last.toEpochDay() - start.toEpochDay() + 1).toInt()
            var sum = 0.0
            var covered = 0
            for (day in 0 until days) {
                val value = usage[start.plusDays(day.toLong()).toString()]
                if (value != null) {
                    sum += value
                    covered++
                }
            }
            if (covered == 0) return@mapNotNull null
            TrendPoint(
                label = start.format(DAY_FORMAT),
                value = sum.toFloat(),
                coveredDays = covered,
                totalDays = days,
                detail = rangeLabel(start, last, today) + missing(covered, days),
            )
        }
        val start = maxOf(endMonday.minusWeeks((WEEKS_PER_WINDOW - 1).toLong()), ElectricityHistory.firstDate)
        return TrendWindow(points, rangeLabel(start, end, today), hasEarlier(earliest, start))
    }

    private fun months(usage: Map<String, Double>, endMonth: YearMonth, today: LocalDate, earliest: String): TrendWindow {
        if (endMonth < ElectricityHistory.firstMonth) return TrendWindow()
        val currentMonth = YearMonth.from(today)
        val points = (MONTHS_PER_WINDOW - 1 downTo 0).mapNotNull { index ->
            val month = endMonth.minusMonths(index.toLong())
            if (month < ElectricityHistory.firstMonth) return@mapNotNull null
            val days = if (month == currentMonth) today.dayOfMonth else month.lengthOfMonth()
            var sum = 0.0
            var covered = 0
            for (day in 1..days) {
                val value = usage[month.atDay(day).toString()]
                if (value != null) {
                    sum += value
                    covered++
                }
            }
            if (covered == 0) return@mapNotNull null
            TrendPoint(
                label = month.format(MONTH_FORMAT),
                value = sum.toFloat(),
                coveredDays = covered,
                totalDays = days,
                detail = month.format(MONTH_WITH_YEAR_FORMAT) + missing(covered, days),
            )
        }
        val start = maxOf(endMonth.minusMonths((MONTHS_PER_WINDOW - 1).toLong()), ElectricityHistory.firstMonth)
        val sameYear = start.year == endMonth.year
        val startText = if (sameYear) start.format(MONTH_FORMAT) else start.format(MONTH_WITH_YEAR_FORMAT)
        val canGoEarlier = hasEarlier(earliest, start.atDay(1))
        return TrendWindow(points, startText + " - " + endMonth.format(MONTH_WITH_YEAR_FORMAT), canGoEarlier)
    }

    private fun hasEarlier(earliest: String, start: LocalDate): Boolean =
        earliest.isNotEmpty() && maxOf(LocalDate.parse(earliest), ElectricityHistory.firstDate) < start

    private fun rangeLabel(start: LocalDate, end: LocalDate, today: LocalDate): String {
        val format = if (start.year == today.year && end.year == today.year) DAY_FORMAT else DAY_WITH_YEAR_FORMAT
        return start.format(format) + " - " + end.format(format)
    }

    private fun missing(covered: Int, total: Int): String =
        if (covered < total) " · 缺 " + (total - covered) + " 天数据" else ""
}
