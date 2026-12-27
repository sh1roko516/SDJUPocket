package com.sh1roko.sdjupocket.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class BarStyleTest {
    @Test fun floatingBarsAndSystemInsetsAreIndependent() {
        val flags = listOf(false, true)
        for (supported in flags) for (inset in flags) for (top in flags) for (bottom in flags) {
            val bars = BarStyle(blurTopBar = true, blurBottomBar = true, floatingTopBar = top, floatingBottomBar = bottom)
            assertEquals(supported && !top, bars.dockedTopBlur(supported))
            assertEquals(supported && !bottom && inset, bars.dockedBottomBlur(supported, inset))
            assertEquals(false, bars.copy(topBarBlurStrength = 0).dockedTopBlur(supported))
            assertEquals(false, bars.copy(bottomBarBlurStrength = 0).dockedBottomBlur(supported, inset))
        }
    }

    @Test fun defaultHostHasNoBlur() {
        assertEquals(false, BarStyle().dockedTopBlur(true))
        assertEquals(false, BarStyle().dockedBottomBlur(true, true))
    }
}
