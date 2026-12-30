package com.sh1roko.sdjupocket.dev

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Test

class DateCalendarTest {
    @Test fun splitWeekIsNavigableInBothMonthsButCountsEachDateOnlyOnce() {
        val first = LocalDate.of(2026, 12, 28)
        val crossing = CalendarWeek(1, first, "1,0,0,2,3,0,0")
        val next = CalendarWeek(2, first.plusWeeks(1), "0,0,1,0,0,0,0")
        val weeks = listOf(crossing, next)
        val december = CalendarMonth(YearMonth.of(2026, 12), weeks)
        val january = CalendarMonth(YearMonth.of(2027, 1), weeks)

        assertEquals(listOf(1), december.rows.map { it.number })
        assertEquals(listOf(1, 2), january.rows.map { it.number })
        assertEquals("2 天有课 · 3 次课", december.summary)
        assertEquals("2 天有课 · 4 次课", january.summary)
    }

    @Test fun distinguishUnreadWeeksFromConfirmedEmptyWeeks() {
        val first = LocalDate.of(2027, 3, 1)
        val march = YearMonth.from(first)
        val empty = CalendarWeek(1, first, "0,0,0,0,0,0,0")
        val unknown = CalendarWeek(2, first.plusWeeks(1), "")
        val occupied = CalendarWeek(3, first.plusWeeks(2), "0,10,0,0,0,1,0")

        assertEquals("本月无课", CalendarMonth(march, listOf(empty)).summary)
        assertEquals("尚未读取", CalendarMonth(march, listOf(unknown)).summary)
        assertEquals("已读 11 次课 · 1 周未读", CalendarMonth(march, listOf(empty, unknown, occupied)).summary)
    }
}
