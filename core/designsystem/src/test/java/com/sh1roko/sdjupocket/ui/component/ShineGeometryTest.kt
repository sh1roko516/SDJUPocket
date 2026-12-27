package com.sh1roko.sdjupocket.ui.component

import org.junit.Assert.assertTrue
import org.junit.Test

class ShineGeometryTest {
    @Test fun gradientIsTransparentBeforeTheDrawBoundsOnBothEdges() {
        for (height in listOf(16f, 24f, 72f, 120f)) {
            val beam = ShineGeometry(height, 9f)
            for (y in listOf(-height / 2, height / 2)) {
                val edge = beam.radius * (1 + beam.slope * beam.slope)
                assertTrue(-beam.extent + beam.slope * y < -edge)
                assertTrue(beam.extent + beam.slope * y > edge)
            }
        }
    }

    @Test fun sweepEntersFromOutsideAndClearsEveryLabelBeforeRepeating() {
        val beam = ShineGeometry(25f, 10f)
        for (width in listOf(36f, 120f, 450f)) {
            assertTrue(beam.center(width, 0f) + beam.extent <= 0f)
            assertTrue(beam.center(width, 0.85f) - beam.extent >= width - 0.001f)
            assertTrue(beam.center(width, 0.40f) < beam.center(width, 0.50f))
        }
    }
}
