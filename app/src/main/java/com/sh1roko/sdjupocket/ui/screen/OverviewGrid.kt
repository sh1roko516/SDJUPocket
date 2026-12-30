package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.workspace.CardWidth
import com.sh1roko.sdjupocket.workspace.WorkspaceCard

internal data class OverviewGridRow(
    val first: WorkspaceCard,
    val second: WorkspaceCard? = null,
    val split: Boolean = false,
    val rightOnly: Boolean = false,
) {
    val cards = listOfNotNull(first, second)
    val key get() = first.instance
}

internal val overviewMargin = 16.dp
internal val overviewGap = 12.dp

internal fun overviewHalfWidth(width: Dp) = (width - overviewMargin * 2 - overviewGap) / 2

// Reserve space for two readable cells, even if a user chose to enlarge the system font.
internal fun supportsOverviewGrid(width: Dp, fontScale: Float) =
    overviewHalfWidth(width) >= 146.dp * fontScale.coerceAtLeast(1f)

/** Only adjacent visible cards can share a row. Never move a later card across a conflict. */
internal fun overviewGrid(cards: List<WorkspaceCard>, width: Dp, fontScale: Float): List<OverviewGridRow> {
    if (!supportsOverviewGrid(width, fontScale)) return cards.map { OverviewGridRow(it) }
    val wide = width >= 612.dp && fontScale <= 1.25f
    return buildList {
        var index = 0
        while (index < cards.size) {
            val first = cards[index++]
            val next = cards.getOrNull(index)
            when (first.width) {
                CardWidth.Full -> add(OverviewGridRow(first))
                CardWidth.Auto -> {
                    // Old workspaces pair only adjacent power and balance summaries on tablets.
                    if (wide && next?.width == CardWidth.Auto && first.pairsWith(next)) {
                        add(OverviewGridRow(first, next, split = true))
                        index++
                    } else add(OverviewGridRow(first))
                }
                CardWidth.Half, CardWidth.Left, CardWidth.Right -> {
                    val partner = when (next?.width) {
                        CardWidth.Half -> next
                        CardWidth.Left, CardWidth.Right -> next.takeIf { first.width != next.width }
                        else -> null
                    }
                    if (partner == null) {
                        add(OverviewGridRow(first, split = true, rightOnly = first.width == CardWidth.Right))
                    } else {
                        index++
                        if (first.width == CardWidth.Right || partner.width == CardWidth.Left) {
                            add(OverviewGridRow(partner, first, split = true))
                        } else add(OverviewGridRow(first, partner, split = true))
                    }
                }
            }
        }
    }
}

private fun WorkspaceCard.pairsWith(other: WorkspaceCard): Boolean = when (item) {
    OverviewItem.Card -> other.item == OverviewItem.Electricity
    OverviewItem.Electricity -> other.item == OverviewItem.Card
    else -> false
}

/**
 * A lazy row stays visible until its tallest card scrolls away. Track each top-aligned
 * cell separately so a shorter card cannot keep a reader active past its own bottom.
 */
internal class OverviewViewport(rows: List<OverviewGridRow>) {
    private val byKey = rows.associateBy { it.key }
    private val heights = mutableStateMapOf<String, Int>()

    fun measured(card: WorkspaceCard, height: Int) {
        heights[card.instance] = height
    }

    fun visible(row: OverviewGridRow, card: WorkspaceCard, top: Int, start: Int, end: Int): Boolean {
        if (row.second == null) return true // visibility of a single card is the lazy item's
        val height = heights[card.instance] ?: return false
        return height > 0 && top < end && top + height > start
    }

    fun <T : Any> reader(key: Any, candidates: Map<String, T>, top: Int, start: Int, end: Int): T? {
        val row = byKey[key] ?: return null
        for (card in row.cards) {
            val binding = candidates[card.instance] ?: continue
            if (visible(row, card, top, start, end)) return binding
        }
        return null
    }
}
