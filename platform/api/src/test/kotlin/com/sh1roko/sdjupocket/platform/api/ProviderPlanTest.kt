package com.sh1roko.sdjupocket.platform.api

import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class ProviderPlanTest {
    @Test fun freezesSelectionAndRejectsAmbiguity() {
        val ids = mutableListOf(7, 3)
        val plan = ProviderPlan(ids)
        ids.clear()
        assertEquals(listOf(7, 3), plan.order)
        assertThrows(UnsupportedOperationException::class.java) { (plan.order as MutableList<*>).clear() }
        assertThrows(IllegalArgumentException::class.java) { ProviderPlan(ids) }
        assertThrows(IllegalArgumentException::class.java) { ProviderPlan(listOf(1, 1)) }
    }

    @Test fun fallbackStopsAtEmptyValuesAndPropagatesFailures() {
        val plan = ProviderPlan(listOf(4, 3, 2))
        assertEquals(ProviderValue(3, 0), plan.firstAvailable { when (it) {
            4 -> null
            3 -> 0
            else -> error("late read")
        } })
        assertNull(plan.firstAvailable<Int> { null })
        assertThrows(CancellationException::class.java) {
            plan.firstAvailable<Int> { check(it == 4); throw CancellationException() }
        }
    }

    @Test fun matchesAcrossSourcesInPriorityOrderWithoutDroppingLocalDuplicates() {
        val rows = mapOf(1 to listOf("book-a", "item", "book-b"), 2 to listOf("book-c", "new"))
        val result = ProviderPlan(listOf(2, 1)).merge(rows::getValue) { it.substringBefore('-') }
        assertEquals(listOf("book-c", "new", "item", "book-b"), result.map { it.preferred.value })
        assertEquals(listOf(2, 1), result.first().originals.keys.toList())
        assertEquals("book-a", result.first().originals[1])
        assertThrows(UnsupportedOperationException::class.java) {
            (result.first().originals as MutableMap<*, *>).clear()
        }
    }

    @Test fun intervalsRespectTouchingEndpointsNestingAndOriginalOrder() {
        val rows = listOf(5 to 10, 1 to 4, 5 to 6, 6 to 7, 10 to 12, 8 to 8)
        assertArrayEquals(booleanArrayOf(true, false, true, true, false, false),
            rows.overlapFlags({ it.first }, { it.second }))
    }
}
