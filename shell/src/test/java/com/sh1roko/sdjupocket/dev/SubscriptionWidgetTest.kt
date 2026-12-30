package com.sh1roko.sdjupocket.dev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionWidgetTest {
    private val card = OverviewCard(
        "开学预览", "2/22 周一 · 首周共 5 次课",
        List(5) { OverviewRow("08:10", "课程 $it", "教室 $it") }, "本地缓存", null,
    )

    @Test fun compactKeepsSpaceForThePluginStatusAndFirstItem() {
        assertEquals(WidgetLayout(1, false, false), widgetLayout(card, 130, 110, 1f))
        assertEquals(WidgetLayout(1, true, false), widgetLayout(card, 250, 110, 1f))
        assertEquals(1, widgetLayout(card, 250, 110, 1.3f).count)
        assertEquals(0, widgetLayout(card, 250, 110, 2f).count)
    }

    @Test fun resizingIncludesMoreRowsBeforeTheFooter() {
        assertEquals(WidgetLayout(3, true, false), widgetLayout(card, 320, 165, 1f))
        assertEquals(WidgetLayout(5, true, true), widgetLayout(card, 320, 260, 1f))
        assertFalse(widgetLayout(card.copy(footer = null), 320, 260, 1f).footer)
        assertTrue(widgetLayout(card, 320, 260, 1.8f).count < 5)
        assertFalse(widgetLayout(card, 320, 260, 1.8f).details)
        assertEquals(1, widgetLayout(card.copy(rows = card.rows.take(1)), 500, 500, 1f).count)
    }

    @Test fun singleEventUsesTallLayoutOnlyWhenItFits() {
        val one = card.copy(rows = card.rows.take(1))
        assertTrue(widgetLayout(one, 260, 315, 1f).spotlight)
        assertFalse(widgetLayout(one, 260, 135, 1f).spotlight)
        assertFalse(widgetLayout(one, 260, 315, 1.8f).spotlight)
        assertFalse(widgetLayout(card, 260, 315, 1f).spotlight)
    }

    @Test fun zeroAndUnavailableStatesNeverLeaveRows() {
        assertEquals(WidgetLayout(0, false, false), widgetLayout(null, 320, 260, 1f))
        assertEquals(0, widgetLayout(card.copy(rows = emptyList()), 320, 260, 1f).count)
        assertEquals(0, widgetLayout(card, 0, 0, 1f).count)
    }
}
