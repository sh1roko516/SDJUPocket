package com.sh1roko.sdjupocket.ui.screen.campus

import org.junit.Assert.assertEquals
import org.junit.Test

class CampusLocationTest {
    @Test
    fun missingOrRestrictedProviderDoesNotBlockRemainingSources() {
        val fixes = listOf("fused", "gps", "network").mapNotNull { provider ->
            withLocationProviderOrNull {
                when (provider) {
                    "fused" -> throw IllegalArgumentException("Provider disappeared")
                    "gps" -> throw SecurityException("Permission changed")
                    else -> provider
                }
            }
        }
        assertEquals(listOf("network"), fixes)
    }

    @Test(expected = IllegalStateException::class)
    fun unexpectedFailureIsNotTreatedAsAMissingProvider() {
        withLocationProviderOrNull<Unit> { error("Unexpected failure") }
    }

    @Test
    fun headingUsesShortestTurnAcrossNorth() {
        assertEquals(2f, shortestHeadingDelta(359f, 1f), 0.001f)
        assertEquals(-2f, shortestHeadingDelta(1f, 359f), 0.001f)
        assertEquals(15f, shortestHeadingDelta(-5f, 10f), 0.001f)
    }
}
