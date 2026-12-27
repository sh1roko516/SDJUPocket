package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ElectricityChartsTest {
    @Test
    fun calendarUsesOnlyVisibleDaysAndKeepsExplicitZeroOnLeapDay() {
        val dates = mapOf("2028-02-29" to 0.0, "2028-02-30" to 2.0, "2028-03-01" to 4.0)
        val lookupOnly = object : Map<String, Double> by dates {
            override val entries: Set<Map.Entry<String, Double>> get() = error("Unexpected full history scan")
        }
        val leapDay = LocalDate.of(2028, 2, 29)
        assertEquals(mapOf(29 to 0.0), ElectricityCharts.heatmap(lookupOnly, 0, leapDay, "").values)
        assertTrue(ElectricityCharts.heatmap(lookupOnly, 0, leapDay.minusDays(1), "").values.isEmpty())
    }

    @Test
    fun balanceSearchSkipsBothOutsideDatesAndPreservesOneRecord() {
        val point = BalanceSnapshot("2026-12-04", 0.0)
        val series = listOf(BalanceSnapshot("2026-11-27", 2.0), point, BalanceSnapshot("2026-12-06", 4.0))
        assertEquals(listOf(point), ElectricityCharts.balance(series, BalanceRange.D7, today))
        assertTrue(ElectricityCharts.balance(series, BalanceRange.D7, today.plusDays(10)).isEmpty())
    }


    /** 2026-12-05，周六 */
    private val today = LocalDate.of(2026, 12, 5)
    private val earliest = LocalDate.of(2026, 9, 1)

    /** 从 9 月 1 日到今天每天 1 度；[missing] 这些天没有数据 */
    private fun usage(vararg missing: LocalDate): Map<String, Double> {
        val result = LinkedHashMap<String, Double>()
        var day = earliest
        while (!day.isAfter(today)) {
            if (day !in missing) result[day.toString()] = 1.0
            day = day.plusDays(1)
        }
        return result
    }

    @Test
    fun dayWindowShowsTheLatestFourteenDays() {
        val window = ElectricityCharts.trend(usage(), BarRange.Day, 0, today, earliest.toString())

        assertEquals(14, window.points.size)
        assertEquals("11/22", window.points.first().label)
        assertEquals("12/5", window.points.last().label)
        assertEquals("11/22 - 12/5", window.title)
        assertTrue(window.canGoEarlier)
        assertTrue(window.points.none { it.partial })
    }

    @Test
    fun dayWindowPagesBackFourteenDaysAtATime() {
        val data = usage()
        val earliestText = earliest.toString()

        assertEquals("11/8 - 11/21", ElectricityCharts.trend(data, BarRange.Day, 1, today, earliestText).title)
        assertEquals("10/11 - 10/24", ElectricityCharts.trend(data, BarRange.Day, 3, today, earliestText).title)
        val fourth = ElectricityCharts.trend(data, BarRange.Day, 4, today, earliestText)
        assertEquals(14, fourth.points.size)
        assertTrue(fourth.canGoEarlier)
    }

    @Test
    fun pagingStopsAtTheEarliestData() {
        val data = usage()
        val earliestText = earliest.toString()

        // 最后一段从历史起始日开始，不能再往前翻。
        val sixth = ElectricityCharts.trend(data, BarRange.Day, 6, today, earliestText)
        assertEquals(12, sixth.points.size)
        assertEquals("9/1 - 9/12", sixth.title)
        assertFalse(sixth.canGoEarlier)
        assertTrue(ElectricityCharts.trend(data, BarRange.Day, 7, today, earliestText).points.isEmpty())
        assertTrue(ElectricityCharts.trend(data, BarRange.Day, 20, today, earliestText).points.isEmpty())
    }

    @Test
    fun weekWindowCountsFromMondayAndEndsToday() {
        val window = ElectricityCharts.trend(usage(), BarRange.Week, 0, today, earliest.toString())

        assertEquals(8, window.points.size)
        assertEquals("10/12", window.points.first().label)
        assertEquals("11/30", window.points.last().label)
        assertEquals("10/12 - 12/5", window.title)
        // 本周只到周六，所以最近的一根柱子是 6 天
        assertEquals(7.0f, window.points.first().value, 1e-6f)
        assertEquals(6.0f, window.points.last().value, 1e-6f)
        assertTrue(window.points.none { it.partial })
        assertTrue(window.canGoEarlier)
    }

    @Test
    fun weekWindowCannotPageBeforeTheEarliestWeek() {
        val data = usage()
        val earliestText = earliest.toString()

        assertTrue(ElectricityCharts.trend(data, BarRange.Week, 5, today, earliestText).canGoEarlier)
        val last = ElectricityCharts.trend(data, BarRange.Week, 6, today, earliestText)
        // 首周从 9 月 1 日开始统计，8 月 31 日不算缺报。
        assertEquals(8, last.points.size)
        assertEquals(6, last.points.first().coveredDays)
        assertEquals(6, last.points.first().totalDays)
        assertEquals("9/1 - 9/6", last.points.first().detail)
        assertFalse(last.points.first().partial)
        assertFalse(last.canGoEarlier)
    }

    @Test
    fun weeksWithMissingDaysAreKeptAndMarked() {
        val missingWednesday = LocalDate.of(2026, 11, 18)
        val window = ElectricityCharts.trend(usage(missingWednesday), BarRange.Week, 0, today, earliest.toString())
        val weekOfNovember16 = window.points.first { it.label == "11/16" }

        assertTrue(weekOfNovember16.partial)
        assertEquals(6.0f, weekOfNovember16.value, 1e-6f)
        assertEquals("11/16 - 11/22 · 缺 1 天数据", weekOfNovember16.detail)

        // 一整周都没有数据的周不画柱子，其它周照常
        val wholeWeek = (19..25).map { LocalDate.of(2026, 10, it) }.toTypedArray()
        val withoutWeek = ElectricityCharts.trend(usage(*wholeWeek), BarRange.Week, 0, today, earliest.toString())
        assertEquals(7, withoutWeek.points.size)
        assertTrue(withoutWeek.points.none { it.label == "10/19" })
    }

    @Test
    fun monthWindowCountsCalendarMonths() {
        val window = ElectricityCharts.trend(usage(), BarRange.Month, 0, today, earliest.toString())

        // 标题也从历史起始月开始。
        assertEquals(listOf("9月", "10月", "11月", "12月"), window.points.map { it.label })
        assertEquals(30.0f, window.points.first { it.label == "9月" }.value, 1e-6f)
        assertEquals(31.0f, window.points.first { it.label == "10月" }.value, 1e-6f)
        assertEquals(5.0f, window.points.last().value, 1e-6f)
        assertEquals("2026年12月", window.points.last().detail)
        assertEquals("9月 - 2026年12月", window.title)
        assertFalse(window.canGoEarlier)
    }

    @Test
    fun monthWindowPagesBack() {
        val data = usage()
        val earliestText = earliest.toString()

        assertFalse(ElectricityCharts.trend(data, BarRange.Month, 1, today, earliestText).canGoEarlier)
        // 9 月是第一个月份，再往前没有数据。
        val september = ElectricityCharts.trend(data, BarRange.Month, 3, today, earliestText)
        assertEquals(listOf("9月"), september.points.map { it.label })
        assertFalse(september.canGoEarlier)
        assertTrue(ElectricityCharts.trend(data, BarRange.Month, 4, today, earliestText).points.isEmpty())
    }

    @Test
    fun titlesShowTheYearWhenTheWindowCrossesYears() {
        val newYear = LocalDate.of(2027, 1, 10)
        val data = usage()

        assertEquals(
            "2026/12/28 - 2027/1/10",
            ElectricityCharts.trend(data, BarRange.Day, 0, newYear, earliest.toString()).title,
        )
        val months = ElectricityCharts.trend(data, BarRange.Month, 0, newYear, earliest.toString())
        assertEquals("2026年9月 - 2027年1月", months.title)
    }

    @Test
    fun heatmapMovesByMonthAndStopsAtTheEarliestMonth() {
        val data = usage()
        val earliestText = earliest.toString()

        val current = ElectricityCharts.heatmap(data, 0, today, earliestText)
        assertEquals(2026, current.year)
        assertEquals(12, current.month)
        assertEquals((1..5).toList(), current.values.keys.sorted())
        assertTrue(current.canGoEarlier)

        val september = ElectricityCharts.heatmap(data, 3, today, earliestText)
        assertEquals(9, september.month)
        assertEquals((1..30).toList(), september.values.keys.sorted())
        assertFalse(september.canGoEarlier)

        assertEquals(september, ElectricityCharts.heatmap(data, 4, today, earliestText))
    }

    @Test
    fun balanceRangeUsesCalendarDaysEvenWhenReadingsAreMissing() {
        val series = (1..10).map { BalanceSnapshot("2026-12-" + it.toString().padStart(2, '0'), it.toDouble()) }
        val earlierBalance = BalanceSnapshot("2026-08-31", 42.0)

        val end = LocalDate.of(2026, 12, 10)
        assertEquals(series.takeLast(7), ElectricityCharts.balance(series, BalanceRange.D7, end))
        assertEquals(series.takeLast(2), ElectricityCharts.balance(series, BalanceRange.D7, end.plusDays(5)))
        assertEquals(series, ElectricityCharts.balance(listOf(earlierBalance) + series, BalanceRange.D365, end))
        assertEquals(series, ElectricityCharts.balance(listOf(earlierBalance) + series, BalanceRange.ALL, end))
    }
}
