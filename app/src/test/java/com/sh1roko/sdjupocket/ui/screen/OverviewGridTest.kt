package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.workspace.CardWidth
import com.sh1roko.sdjupocket.workspace.WorkspaceCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OverviewGridTest {
    private fun card(width: CardWidth = CardWidth.Half) =
        WorkspaceCard.create(OverviewItem.Clock).copy(width = width)

    @Test fun wideLayoutKeepsLegacyOrderIncludingReversedPair() {
        val cards = listOf(OverviewItem.Station, OverviewItem.Card, OverviewItem.Electricity, OverviewItem.Schedule)
            .map { WorkspaceCard.create(it) }
        val rows = overviewGrid(cards, 612.dp, 1.25f)
        assertEquals(cards, rows.flatMap { it.cards })
        assertEquals(3, rows.size)
        assertTrue(rows[1].split)
        assertEquals(4, overviewGrid(cards, 611.dp, 1f).size)
        assertEquals(4, overviewGrid(cards, 720.dp, 1.26f).size)
        assertEquals(3, overviewGrid(listOf(cards[1], cards[3], cards[2]), 720.dp, 1f).size)
        assertEquals(2, overviewGrid(listOf(cards[1].copy(width = CardWidth.Full), cards[2]), 720.dp, 1f).size)
    }

    @Test fun fixedColumnsWrapConflictsAndNeverSkipOverAnInterveningCard() {
        val right = card(CardWidth.Right)
        val secondRight = card(CardWidth.Right)
        val left = card(CardWidth.Left)
        val full = card(CardWidth.Full)
        val loose = card()
        val rows = overviewGrid(listOf(right, secondRight, left, loose, full, card()), 360.dp, 1f)
        assertEquals(5, rows.size)
        assertTrue(rows[0].rightOnly)
        assertEquals(listOf(right), rows[0].cards)
        assertEquals(listOf(left, secondRight), rows[1].cards)
        assertEquals(OverviewGridRow(loose, split = true), rows[2])
        assertEquals(OverviewGridRow(full), rows[3])
        assertTrue(rows[4].split)
    }

    @Test fun halfYieldsToEitherFixedSideAndFallbackRetainsTheSavedOrder() {
        val left = card(CardWidth.Left)
        val right = card(CardWidth.Right)
        val a = card()
        val b = card()
        val cards = listOf(a, left, right, b)
        val grid = overviewGrid(cards, 360.dp, 1f)
        assertEquals(listOf(listOf(left, a), listOf(b, right)), grid.map { it.cards })
        for (rows in listOf(overviewGrid(cards, 320.dp, 1f), overviewGrid(cards, 360.dp, 1.4f))) {
            assertEquals(cards, rows.map { it.first })
            assertTrue(rows.none { it.split })
        }
        assertEquals(grid, overviewGrid(cards, 360.dp, 1f))
    }

    @Test fun everySequenceKeepsEachInstanceOnceEvenWhenAllTypesMatch() {
        val variants = CardWidth.entries
        for (n in 0 until variants.size * variants.size * variants.size) {
            val cards = listOf(n, n / variants.size, n / variants.size / variants.size)
                .map { card(variants[it % variants.size]) }
            val grid = overviewGrid(cards, 390.dp, 1f)
            assertEquals(cards.toSet(), grid.flatMap { it.cards }.toSet())
            assertEquals(cards.size, grid.sumOf { it.cards.size })
            assertEquals(grid.size, grid.distinctBy { it.key }.size)
            grid.forEach {
                assertFalse(it.rightOnly && it.second != null)
                assertEquals(it.first.width == CardWidth.Right, it.rightOnly)
                assertFalse(it.second?.width == CardWidth.Left)
                assertEquals(it.first.width !in listOf(CardWidth.Full, CardWidth.Auto), it.split)
            }
        }
    }

    @Test fun readVisibilityUsesRowKeysWithoutMixingCapabilitiesOrInstances() {
        val host = card()
        val right = card().copy(type = "sample.plugin/course")
        val left = right.copy(instance = card().instance)
        val exam = card().copy(type = "sample.plugin/exams")
        val cards = listOf(host, right, left, exam)
        val grid = overviewGrid(cards, 360.dp, 1f)
        val readers = mapOf(right.instance to 1, left.instance to 2, "hidden" to 3)
        val viewport = OverviewViewport(grid)
        assertNull(viewport.reader(host.instance, readers, 0, 0, 200))
        cards.forEach { viewport.measured(it, 60) }
        assertEquals(1, viewport.reader(host.instance, readers, 0, 0, 200))
        assertEquals(2, viewport.reader(left.instance, readers, 10, 0, 200))
        assertEquals(4, viewport.reader(left.instance, mapOf(exam.instance to 4), 10, 0, 200))
        assertNull(viewport.reader("hidden", readers, 0, 0, 200))
        val narrow = OverviewViewport(overviewGrid(cards, 320.dp, 1f))
        assertNull(narrow.reader(host.instance, readers, 0, 0, 200))
        assertEquals(1, narrow.reader(right.instance, readers, 0, 0, 200))
    }

    @Test fun tallCellDoesNotKeepAnOffscreenNeighborActive() {
        val short = card()
        val tall = card()
        val row = overviewGrid(listOf(short, tall), 360.dp, 1f).single()
        val viewport = OverviewViewport(listOf(row))
        viewport.measured(short, 120)
        viewport.measured(tall, 310)
        val readers = mapOf(short.instance to "short", tall.instance to "tall")
        assertEquals("short", viewport.reader(row.key, readers, -135, -16, 800))
        assertEquals("tall", viewport.reader(row.key, readers, -136, -16, 800))
        assertNull(viewport.reader(row.key, readers - tall.instance, -140, -16, 800))
        assertFalse(viewport.visible(row, tall, 800, -16, 800))
        viewport.measured(short, 180)
        assertEquals("short", viewport.reader(row.key, readers, -140, -16, 800))
    }
}
