package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.data.remote.seat.SeatPage
import com.sh1roko.sdjupocket.data.remote.seat.SeatQuery
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BookingChoicesTest {
    private val today = LocalDate.of(2026, 12, 21)
    private val tomorrow = today.plusDays(1)
    private val page = SeatPage(
        days = listOf(today, tomorrow), day = today,
        buildings = listOf("a" to "A", "b" to "B"), building = "a",
    )

    @Test fun pendingSelectionFollowsLatestRequestWithoutChangingServerOptions() {
        val initial = requireNotNull(page.choices())
        val pending = initial.pending(SeatQuery(day = tomorrow, room = true, building = "b"))
        assertEquals(tomorrow, pending.day)
        assertEquals("b", pending.building)
        assertEquals(page.days, pending.days)
        assertEquals(page.buildings, pending.buildings)
        assertEquals(initial, pending.pending(SeatQuery(day = today, room = true, building = "a")))
        assertEquals(today, initial.day)
    }

    @Test fun unknownDayAndBuildingDoNotInventChoices() {
        val initial = requireNotNull(page.choices())
        assertEquals(initial, initial.pending(SeatQuery(day = today.minusDays(1), room = true, building = "missing")))
        assertNull(SeatPage().choices())
    }
}
