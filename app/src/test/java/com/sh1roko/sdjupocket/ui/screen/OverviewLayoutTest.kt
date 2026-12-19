package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewLayout
import com.sh1roko.sdjupocket.data.remote.jwgl.Exam
import com.sh1roko.sdjupocket.data.remote.jwgl.ExamGroup
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class OverviewLayoutTest {
    @Test fun hiddenCardsKeepTheirPositionAndCanAllBeHidden() {
        val moved = OverviewLayout().move(OverviewItem.Plan, 0).show(OverviewItem.Plan, false)
        val restored = OverviewLayout.decode(moved.encode())
        assertEquals(moved, restored)
        assertEquals(OverviewItem.Plan, restored.show(OverviewItem.Plan, true).visible.first())
        val empty = moved.copy(hidden = OverviewItem.entries.toSet())
        assertEquals(empty, OverviewLayout.decode(empty.encode()))
        assertEquals(0, empty.visible.size)
    }

    @Test fun wideLayoutKeepsOrderIncludingReversedPair() {
        val items = listOf(OverviewItem.Station, OverviewItem.Card, OverviewItem.Electricity, OverviewItem.Schedule)
        assertEquals(items, overviewRows(items, true).flatten())
        assertEquals(3, overviewRows(items, true).size)
        assertEquals(4, overviewRows(items, false).size)
        assertEquals(3, overviewRows(listOf(OverviewItem.Card, OverviewItem.Plan, OverviewItem.Electricity), true).size)
    }

    @Test fun layoutValidatesIdsAndKeepsMissingItemsDisabled() {
        assertThrows(IllegalArgumentException::class.java) { OverviewLayout.decode("clock,-clock") }
        assertThrows(NoSuchElementException::class.java) { OverviewLayout.decode("bad") }
        assertEquals(listOf(OverviewItem.Clock), OverviewLayout.decode("clock").visible)
    }

    @Test fun nearestExamIgnoresFinishedAndStaleRowsAndPreservesUnknownTimes() {
        fun exam(time: String) = Exam(time, "", time, "", emptyMap())
        val rows = listOf(
            ExamGroup(true, listOf(exam("2027-01-03")), emptyList()),
            ExamGroup(false, listOf(exam("待定"), exam("2027年1月5日 8:30"), exam("2027-01-02 08:00~09:00"),
                exam("2027-01-02 08:45-10:00"), exam("2027-01-01")), emptyList()),
        )
        val result = upcomingExams(rows, LocalDateTime.parse("2027-01-02T09:00"))
        assertEquals(listOf("2027-01-02 08:45-10:00", "2027年1月5日 8:30", "待定"), result.map { it.time })
    }
}
