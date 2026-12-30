package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.workspace.CardWidth
import com.sh1roko.sdjupocket.workspace.Workspace
import com.sh1roko.sdjupocket.workspace.WorkspaceCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class WorkspaceGridTest {
    @Test fun swappingPinnedInstancesPreservesSlotsHiddenCardsAndDateSettings() {
        val right = WorkspaceCard.create(OverviewItem.Schedule, offset = 1).copy(width = CardWidth.Right)
        val left = WorkspaceCard.create(OverviewItem.Schedule).copy(width = CardWidth.Left)
        val hidden = WorkspaceCard.create(OverviewItem.Plan).copy(visible = false)
        val before = Workspace("test", "课表", cards = listOf(right, hidden, left))
        val after = before.swapCardSlots(left, right)
        assertSame(hidden, after.cards[1])
        val row = overviewGrid(after.cards.filter { it.visible }, 360.dp, 1f).single()
        assertEquals(right.copy(width = CardWidth.Left), row.first)
        assertEquals(left.copy(width = CardWidth.Right), row.second)
        assertSame(after, after.swapCardSlots(left, right))
        assertSame(before, before.swapCardSlots(left, left))
    }
}
