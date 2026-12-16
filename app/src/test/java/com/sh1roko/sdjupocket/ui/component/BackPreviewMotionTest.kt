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

    @Test fun continuousSystemProgressWinsOverTouchCoordinatesIncludingOnReversal() {
        val gesture = SystemBackProgress(NavigationEvent.EDGE_RIGHT, 1070f, 1080)
        assertEquals(0.67f, gesture.update(0.67f, 780f), 0f)
        assertEquals(0.03f, gesture.update(0.03f, 600f), 0f)
        assertEquals(0f, gesture.update(0f, 450f), 0f)
    }

    @Test fun zeroProgressCanUseMovementFromEitherSystemEdge() {
        val left = SystemBackProgress(NavigationEvent.EDGE_LEFT, 10f, 1000)
        val right = SystemBackProgress(NavigationEvent.EDGE_RIGHT, 990f, 1000)
        assertEquals(0.4f, left.update(0f, 410f), 0f)
        assertEquals(0.4f, right.update(0f, 590f), 0f)
        assertEquals(0f, right.update(0f, 990f), 0f)
        assertEquals(0.25f, right.update(0.25f, 980f), 0f)
    }

    @Test fun stalledSystemGestureDoesNotInventTravel() {
        val gesture = SystemBackProgress(NavigationEvent.EDGE_RIGHT, 1080f, 1080)
        repeat(5) { assertEquals(0f, gesture.update(0f, 1080f), 0f) }
        assertEquals(0f, gesture.update(0f, Float.NaN), 0f)
        assertEquals(0f, SystemBackProgress(0, 0f, 0).update(0f, 60f), 0f)
    }

    @Test fun defaultDoesNotClaimHorizontalDrags() {
        assertEquals(BackGestures(predictive = true, swipe = false), BackGestures())
    }
}
