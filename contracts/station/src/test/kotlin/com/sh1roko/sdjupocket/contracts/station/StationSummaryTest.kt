package com.sh1roko.sdjupocket.contracts.station

import com.sh1roko.sdjupocket.contracts.station.StationSummary.Ready
import org.junit.Assert.*
import org.junit.Test

class StationSummaryTest {
    @Test fun countedRowsMustFitTheParcelPageAndOnlyAFullPageMayBeLimited() {
        for (count in listOf(-1, 0, 1, 99, 100, 101, Int.MAX_VALUE)) {
            for (limited in listOf(false, true)) {
                val valid = if (limited) count == 100 else count in 0..100
                assertEquals(valid, Ready.isValid(count, limited))
                if (valid) assertEquals(count, Ready(count, limited).count)
                else assertThrows(IllegalArgumentException::class.java) { Ready(count, limited) }
            }
        }
    }
}
