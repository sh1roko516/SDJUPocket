package com.sh1roko.sdjupocket.ui.viewmodel

import com.sh1roko.sdjupocket.data.repository.CardRange
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SamplePreviewTest {
    private val today = LocalDate.of(2027, 1, 1)

    @Test fun electricityEndsYesterdayWithTodaysBalance() {
        val data = SamplePreview.electricity(today).data
        assertEquals("2026-12-31", data.usageByDate.keys.maxOrNull())
        assertEquals("2027-01-01", data.balanceSeries.last().date)
        assertEquals(data.yesterdayUsage, data.usageByDate["2026-12-31"])
    }

    @Test fun previewRangeOnlyFiltersVisibleRows() {
        val all = SamplePreview.card(CardRange.All, today)
        val month = SamplePreview.card(CardRange.ThisMonth, today)
        assertEquals(all.data, month.data)
        assertEquals(40, all.transactions.total)
        assertEquals(1, month.transactions.total)
        assertTrue(month.data.yearSpend < month.data.totalSpend)
    }
}
