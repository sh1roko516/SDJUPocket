package com.sh1roko.sdjupocket.ui.component

import androidx.navigationevent.NavigationEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackPreviewMotionTest {
    @Test fun progressHasADeadZoneAndSaturates() {
        assertEquals(0f, backProgress(-0.1f), 0f)
        assertEquals(0f, backProgress(0.015f), 0f)
        assertEquals(1f, backProgress(1.1f), 0f)
        val samples = (0..100).map { backProgress(it / 100f) }
        assertTrue(samples.zipWithNext().all { (a, b) -> b >= a })
        assertTrue(backProgress(0.5f) > 0.5f)
    }

    @Test fun shadingRespectsTheScreenBounds() {
        assertEquals(0f, backScrim(0f, 360f), 0f)
        assertEquals(0f, backScrim(8f, 0f), 0f)
        assertEquals(96f / 255f, backScrim(56f, 360f), 0.0001f)
        assertEquals(60f / 255f, backScrim(180f, 360f), 0.0001f)
        assertEquals(0f, backScrim(400f, 360f), 0f)
    }

    @Test fun reportedEdgeWinsAndMissingEdgesUseInitialContact() {
        assertEquals(1f, backDirection(NavigationEvent.EDGE_LEFT, 900f, 1080), 0f)
        assertEquals(-1f, backDirection(NavigationEvent.EDGE_RIGHT, 0f, 1080), 0f)
        assertEquals(1f, backDirection(-1, 5f, 1080), 0f)
        assertEquals(-1f, backDirection(-1, 1070f, 1080), 0f)
    }

    @Test fun stalledOrInvalidProgressNeverAdvancesThePage() {
        assertEquals(0f, backProgress(0f), 0f)
        assertEquals(0f, backProgress(Float.NaN), 0f)
        assertEquals(0f, backProgress(Float.POSITIVE_INFINITY), 0f)
    }

    @Test fun slowStartRevealsOnlyTheBeginningOfThePreview() {
        assertTrue(backProgress(0.10f) in 0.15f..0.18f)
        // A one-percent input step must not jump through a large part of the preview.
        val samples = (0..100).map { backProgress(it / 100f) }
        assertTrue(samples.zipWithNext().all { (a, b) -> b - a <= 0.021f })
    }

    @Test fun aDragCanPauseAndReverseAllTheWayToTheEdge() {
        val samples = listOf(0f, 0.1f, 0.4f, 0.4f, 0.1f, 0.01f, 0f).map(::backProgress)
        assertTrue(samples[2] > samples[1])
        assertEquals(samples[2], samples[3], 0f)
        assertEquals(samples[1], samples[4], 0f)
        assertEquals(0f, samples[5], 0f)
        assertEquals(0f, samples[6], 0f)
    }

    @Test fun defaultDoesNotClaimHorizontalDrags() {
        assertEquals(BackGestures(predictive = true, swipe = false), BackGestures())
    }
}
