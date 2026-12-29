package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.contracts.card.*
import com.sh1roko.sdjupocket.data.model.CardTx
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CardHistoryTest {
    @Test
    fun continuationRequiresTheSameStatementAndAnIncreasedLimit() {
        val cursor = AppDatabase.CardCursor(1L, "a", "b", 42L, "2026-12-10 09:00", 4L, 200, 250, 15.0, 0.0)
        assertTrue(cursor.matches(1L, "a", "b", 42L, 400))
        assertFalse(cursor.matches(2L, "a", "b", 42L, 400))
        assertFalse(cursor.matches(1L, "a", "c", 42L, 400))
        assertFalse(cursor.matches(1L, "a", "b", 43L, 400))
        assertFalse(cursor.matches(1L, "a", "b", 42L, 200))
    }

    @Test
    fun appendingAPageKeepsEarlierDaysAndMergesASplitMinuteInOrder() {
        val first = listOf(tx("2026-12-05 10:00", 1.0), tx("2026-12-04 12:30", 2.0))
        val next = listOf(tx("2026-12-04 12:30", -10.0, "充值"), tx("2026-12-03 11:30", 3.0))
        val groups = first.groupByDay()
        val combined = groups.appendTransactions(next)
        assertEquals((first + next).groupByDay(), combined)
        assertSame(groups.first(), combined.first())
        assertEquals(2.0, combined[1].spend, 0.0)
    }


    private fun tx(time: String, amount: Double, type: String = "消费", merchant: String = "一食堂") =
        CardTx(txId = time + amount, time = time, merchant = merchant, amount = amount, type = type)

    @Test
    fun rangesAroundASaturday() {
        val saturday = LocalDate.of(2026, 12, 5)

        assertEquals(DateRange(LocalDate.of(2026, 11, 30), saturday), CardRange.ThisWeek.resolve(saturday))
        assertEquals(DateRange(LocalDate.of(2026, 11, 23), LocalDate.of(2026, 11, 29)), CardRange.LastWeek.resolve(saturday))
        assertEquals(DateRange(LocalDate.of(2026, 12, 1), saturday), CardRange.ThisMonth.resolve(saturday))
        assertEquals(DateRange(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)), CardRange.LastMonth.resolve(saturday))
        assertNull(CardRange.All.resolve(saturday))
    }

    @Test
    fun rangesAcrossYearAndMonthBoundaries() {
        val thirdOfJanuary = LocalDate.of(2026, 1, 3)

        // 1 月 3 日是周六：本周从 2025 年 12 月 29 日（周一）开始
        assertEquals(DateRange(LocalDate.of(2025, 12, 29), thirdOfJanuary), CardRange.ThisWeek.resolve(thirdOfJanuary))
        assertEquals(DateRange(LocalDate.of(2025, 12, 22), LocalDate.of(2025, 12, 28)), CardRange.LastWeek.resolve(thirdOfJanuary))
        assertEquals(DateRange(LocalDate.of(2025, 12, 1), LocalDate.of(2025, 12, 31)), CardRange.LastMonth.resolve(thirdOfJanuary))

        // 周日：本周就是到周日为止，上周是再往前一周
        val sunday = LocalDate.of(2026, 12, 6)
        assertEquals(DateRange(LocalDate.of(2026, 11, 30), sunday), CardRange.ThisWeek.resolve(sunday))
        assertEquals(DateRange(LocalDate.of(2026, 11, 23), LocalDate.of(2026, 11, 29)), CardRange.LastWeek.resolve(sunday))

        // 3 月 30 日：上个月是 2 月，到 28 日为止
        assertEquals(DateRange(LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 28)), CardRange.LastMonth.resolve(LocalDate.of(2026, 3, 30)))
    }

    @Test
    fun rangeBoundsMatchTheStoredTimeFormat() {
        val range = CardRange.LastWeek.resolve(LocalDate.of(2026, 12, 5))!!

        assertEquals("2026-11-23 00:00", range.fromTime)
        assertEquals("2026-11-29 23:59", range.toTime)
        assertEquals("11/23 - 11/29", range.title)
        assertEquals("2025/12/29 - 1/3", DateRange(LocalDate.of(2025, 12, 29), LocalDate.of(2026, 1, 3)).title)
    }

    @Test
    fun totalsSeparateSpendingFromRecharges() {
        val rows = listOf(
            tx("2026-12-04 12:10", 8.5),
            tx("2026-12-04 07:30", 4.0),
            tx("2026-12-04 09:00", -100.0, type = "充值"),
        )

        assertEquals(CardTotals(spend = 12.5, recharge = 100.0, count = 3), rows.totals())
    }

    @Test
    fun transactionsAreGroupedByDayInTheOrderTheyCome() {
        val rows = listOf(
            tx("2026-12-04 12:10", 8.5),
            tx("2026-12-04 07:30", 4.0),
            tx("2026-12-04 09:00", -100.0, type = "充值"),
            tx("2026-12-03 18:20", 6.0),
        )

        val days = rows.groupByDay()

        assertEquals(listOf("2026-12-04", "2026-12-03"), days.map { it.date })
        assertEquals(12.5, days[0].spend, 1e-9)
        assertEquals(6.0, days[1].spend, 1e-9)
        assertEquals(3, days[0].rows.size)
    }
}
