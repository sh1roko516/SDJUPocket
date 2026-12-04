package com.sh1roko.sdjupocket.ui.screen.campus

import com.sh1roko.sdjupocket.data.map.CampusBounds
import com.sh1roko.sdjupocket.data.map.MapPoint
import kotlin.math.floor

private const val TREE_DRAW_BUDGET = 160

/** World-aligned grids keep tree positions stable as the viewport pans. */
internal class CampusTreeIndex(trees: List<MapPoint>) {
    private val levels = listOf(4, 8, 16, 32, 64, 128, 256).map { size ->
        val cellSize = size.toFloat()
        val cells = HashMap<Pair<Int, Int>, MapPoint>()
        for (tree in trees) {
            cells.putIfAbsent(tree.x.cell(cellSize) to tree.y.cell(cellSize), tree)
        }
        Level(cellSize, cells)
    }

    fun visibleTrees(viewport: CampusBounds, minimumSpacing: Float): Sequence<MapPoint> {
        val level = levels.firstOrNull {
            val columns = viewport.right.cell(it.cellSize) - viewport.left.cell(it.cellSize) + 1L
            val rows = viewport.bottom.cell(it.cellSize) - viewport.top.cell(it.cellSize) + 1L
            it.cellSize >= minimumSpacing && columns * rows <= TREE_DRAW_BUDGET
        } ?: levels.last()
        val left = viewport.left.cell(level.cellSize)
        val right = viewport.right.cell(level.cellSize)
        val top = viewport.top.cell(level.cellSize)
        val bottom = viewport.bottom.cell(level.cellSize)
        val visibleCells = (right - left + 1L) * (bottom - top + 1L)
        val candidates = if (visibleCells <= TREE_DRAW_BUDGET) {
            sequence {
                for (row in top..bottom) for (column in left..right) {
                    level.cells[column to row]?.let { yield(it) }
                }
            }
        } else {
            level.cells.values.asSequence()
        }
        return candidates.filter {
            it.x in viewport.left..viewport.right && it.y in viewport.top..viewport.bottom
        }.take(TREE_DRAW_BUDGET)
    }

    private data class Level(val cellSize: Float, val cells: Map<Pair<Int, Int>, MapPoint>)
}

private fun Float.cell(cellSize: Float): Int = floor(this / cellSize).toInt()
