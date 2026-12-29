package com.sh1roko.sdjupocket.ui.screen.campus

import org.junit.Assert.assertEquals
import org.junit.Test

class CampusLocationTest {
    @Test
    fun rejectFixesFromBeforeRegistrationAndWithoutAccuracy() {
        val start = 500_000_000L
        val now = start + 2_000_000L
        assertEquals(2L, campusFixAgeMillis(start, now, start, 5f))
        assertEquals(null, campusFixAgeMillis(start, now, start - 1, 5f))
        assertEquals(null, campusFixAgeMillis(start, now, now + 1, 5f))
        assertEquals(null, campusFixAgeMillis(start, start + 40_000_000_000L, start, 5f))
        for (accuracy in listOf(null, Float.NaN, Float.POSITIVE_INFINITY, -1f)) {
            assertEquals(null, campusFixAgeMillis(start, now, now, accuracy))
        }
    }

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
