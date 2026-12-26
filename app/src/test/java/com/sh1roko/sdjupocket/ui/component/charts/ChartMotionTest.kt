package com.sh1roko.sdjupocket.ui.component.charts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartMotionTest {
    @Test fun allBarsFinishTogetherWithoutOvershoot() {
        for (count in listOf(1, 5, 14, 365)) {
            for (index in 0 until count) {
                var last = chartFraction(0f, index, count)
                assertEquals(0f, last, 0f)
                for (frame in 1..60) {
                    val value = chartFraction(frame / 60f, index, count)
                    assertTrue(value in last..1f)
                    last = value
                }
                assertEquals(1f, last, 0f)
            }
        }
    }

    @Test fun leadingBarsStartBeforeTrailingBars() {
        assertTrue(chartFraction(0.15f, 0, 7) > 0f)
        assertEquals(0f, chartFraction(0.15f, 6, 7), 0f)
        assertEquals(1f, chartFraction(1f), 0f)
    }
}
