package com.sh1roko.sdjupocket.ui.screen.campus

import com.sh1roko.sdjupocket.data.map.CampusBounds
import com.sh1roko.sdjupocket.data.map.MapPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CampusTreeIndexTest {
    @Test
    fun denseTreesStayWithinTheDrawBudgetAtDifferentScales() {
        val trees = (-128..128 step 2).flatMap { y ->
            (-128..128 step 2).map { x -> MapPoint(x.toFloat(), y.toFloat()) }
        }
        val index = CampusTreeIndex(trees)
        val wide = index.visibleTrees(CampusBounds(-126f, -126f, 127f, 127f), 1f).toList()
        val close = index.visibleTrees(CampusBounds(-32f, -32f, 31f, 31f), 1f).toList()

        assertTrue(wide.size in 1..160)
        assertTrue(close.size in 1..160)
        assertTrue(close.all { it.x in -32f..31f && it.y in -32f..31f })
        assertTrue(close.any { close.first().x + 8f == it.x })
    }

    @Test
    fun panningKeepsRepresentativesStableInTheSharedArea() {
        val trees = (-20..20).map { MapPoint(it.toFloat(), -1f) }
        val index = CampusTreeIndex(trees)
        val left = index.visibleTrees(CampusBounds(-16f, -4f, 8f, 4f), 4f).toList()
        val right = index.visibleTrees(CampusBounds(-14f, -4f, 10f, 4f), 4f).toList()
        val sharedRange = -14f..8f

        assertEquals(left.filter { it.x in sharedRange }, right.filter { it.x in sharedRange })
        assertEquals(listOf(-12f, -8f, -4f, 0f, 4f, 8f), right.map { it.x })
    }
}
