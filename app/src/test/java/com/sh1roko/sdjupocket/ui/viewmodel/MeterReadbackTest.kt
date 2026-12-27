package com.sh1roko.sdjupocket.ui.viewmodel

import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MeterReadbackTest {
    @Test
    fun cachedBalanceIsDatedAndNeverOverridesAFreshZero() {
        val snapshot = BalanceSnapshot("2026-12-05", 12.5)
        val cached = DadaUiState().withCachedBalance(snapshot)
        assertTrue(cached.staleBalance)
        assertEquals(snapshot.date, cached.cachedDate)
        assertEquals(12.5, requireNotNull(cached.balance), 0.0)
        val fresh = DadaUiState(balance = 0.0)
        assertSame(fresh, fresh.withCachedBalance(snapshot))
    }

    @Test
    fun calendarPagingReusesOtherChartsUntilTheDayChanges() {
        val today = LocalDate.of(2026, 12, 10)
        val state = SamplePreview.electricity(today)
        val earlier = state.copy(heatmapOffset = 1).withCharts(today, previous = state)
        assertEquals(11, earlier.heatmap.month)
        assertSame(state.balance, earlier.balance)
        assertSame(state.trend, earlier.trend)
        val tomorrow = earlier.withCharts(today.plusDays(1), previous = earlier)
        assertNotSame(earlier.trend, tomorrow.trend)
        assertEquals(29, tomorrow.balance.size)
    }
}
