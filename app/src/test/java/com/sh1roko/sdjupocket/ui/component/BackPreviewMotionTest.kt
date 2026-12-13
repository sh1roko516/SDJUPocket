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

    @Test fun edgeBandStaysInsideThePage() {
        assertEquals(0, edgeBandTop(400, 562))
        val top = edgeBandTop(2400, 562)
        assertTrue(1200 in top until top + 562)
        assertTrue(660 !in top until top + 562)
    }

    @Test fun diagonalBackDoesNotCaptureVerticalScroll() {
        assertTrue(edgeDragIsVertical(6f, -36f, 20f))
        assertTrue(!edgeDragIsVertical(70f, 25f, 20f))
        assertTrue(!edgeDragIsVertical(0f, 8f, 20f))
    }

    @Test fun edgeBackCommitsOnTravelOrFlingAndCancelsOnReversal() {
        fun commit(distance: Float, speed: Float) = commitEdgeBack(distance, speed, 1080f, 2.8125f)
        assertTrue(commit(400f, 0f))
        assertTrue(commit(90f, 1800f))
        assertTrue(!commit(90f, 0f))
        assertTrue(!commit(400f, -1800f))
        assertTrue(!commit(16f, 1800f))
    }

    @Test fun defaultDoesNotClaimHorizontalDrags() {
        assertEquals(BackGestures(predictive = true, swipe = false), BackGestures())
    }
}
