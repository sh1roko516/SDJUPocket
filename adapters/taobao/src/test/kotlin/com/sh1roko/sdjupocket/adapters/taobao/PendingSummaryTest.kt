package com.sh1roko.sdjupocket.adapters.taobao

import com.sh1roko.sdjupocket.contracts.station.StationSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PendingSummaryTest {
    @Test fun distinguishExactCountsFromTruncationAndInvalidProjections() {
        for (count in listOf(0, 1, 99, 100)) {
            assertEquals(StationSummary.Ready(count, false), taobaoPendingSummary(count, false))
        }
        assertEquals(StationSummary.Ready(100, true), taobaoPendingSummary(100, true))
        for (count in listOf(0, 1, 99)) assertNull(taobaoPendingSummary(count, true))
        for (count in listOf(-1, 101, Int.MAX_VALUE)) {
            assertNull(taobaoPendingSummary(count, false))
            assertNull(taobaoPendingSummary(count, true))
        }
    }
}
