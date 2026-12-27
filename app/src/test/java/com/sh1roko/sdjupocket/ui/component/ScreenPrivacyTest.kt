package com.sh1roko.sdjupocket.ui.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenPrivacyTest {
    @Test fun nestedProtectedPagesReleaseTheFlagOnlyAfterTheLastOwnerLeaves() {
        val changes = mutableListOf<Boolean>()
        val privacy = ScreenPrivacy({ false }) { changes += it }
        privacy.enter(true)
        privacy.enter(true)
        privacy.leave(true)
        assertEquals(listOf(true), changes)
        assertFalse(privacy.shouldDetect)
        privacy.leave(true)
        assertEquals(listOf(true, false), changes)
        assertFalse(privacy.shouldDetect)
    }

    @Test fun aPreexistingWindowFlagIsNeverCleared() {
        val privacy = ScreenPrivacy({ true }) { error("Window was already secure") }
        privacy.enter(true)
        privacy.leave(true)
    }

    @Test fun detectionIsScopedToAnyNumberOfUnprotectedPrivacyPages() {
        val privacy = ScreenPrivacy({ false }) { error("Screenshots are allowed") }
        assertFalse(privacy.shouldDetect)
        privacy.enter(false)
        privacy.enter(false)
        assertTrue(privacy.shouldDetect)
        privacy.leave(false)
        assertTrue(privacy.shouldDetect)
        privacy.leave(false)
        assertFalse(privacy.shouldDetect)
    }

    @Test fun overlappingPageTransitionsFavorProtectionAndRestoreDetection() {
        var secure = false
        val privacy = ScreenPrivacy({ secure }) { secure = it }
        privacy.enter(false)
        privacy.enter(true)
        assertTrue(secure)
        assertFalse(privacy.shouldDetect)
        privacy.leave(true)
        assertFalse(secure)
        assertTrue(privacy.shouldDetect)
        privacy.leave(false)
        assertFalse(privacy.shouldDetect)
    }
}
