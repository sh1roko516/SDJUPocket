package com.sh1roko.sdjupocket.data.repository

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ElectricityEstimateTest {
    private val today = LocalDate.of(2026, 12, 7)

    @Test
    fun includesSeptemberFirstAndLightlyWeightsMoreRecentDays() {
        val usage = mapOf(
            "2026-09-01" to 2.0,
            "2026-11-07" to 4.0,
            "2026-11-22" to 6.0,
            "2026-12-07" to 10.0,
        )
        val remainingKwh = 110.0
        val dailyUsage = (2.0 + 4.0 + 6.0 * 1.15 + 10.0 * 1.30) / (1.0 + 1.0 + 1.15 + 1.30)

        assertEquals(remainingKwh / dailyUsage, estimateElectricityDays(remainingKwh, usage, today)!!, 1e-9)
    }

    @Test
    fun ignoresMissingAndInvalidDaysButCountsRecordedZeroUse() {
        val usage = mapOf(
            "2026-08-31" to 99.0,
            "2026-09-01" to 4.0,
            "2026-09-03" to 0.0,
            "2026-09-04" to -1.0,
            "2026-09-05" to Double.NaN,
            "2026-09-06" to Double.POSITIVE_INFINITY,
            "2026-02-30" to 99.0,
            "2026-12-08" to 99.0,
        )

        assertEquals(10.0, estimateElectricityDays(20.0, usage, today)!!, 1e-9)
    }

    @Test
    fun handlesNoUseAndEmptyOrInvalidBalance() {
        assertNull(estimateElectricityDays(100.0, emptyMap(), today))
        assertNull(estimateElectricityDays(100.0, mapOf("2026-09-01" to 0.0), today))
        val usage = mapOf("2026-09-01" to 4.0)
        assertNull(estimateElectricityDays(-1.0, usage, today))
        assertNull(estimateElectricityDays(Double.NaN, usage, today))
        assertEquals(0.0, estimateElectricityDays(0.0, usage, today)!!, 0.0)
    }
}
