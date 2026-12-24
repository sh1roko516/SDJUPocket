package com.sh1roko.sdjupocket.ui.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Test

class WeChatAccountInfoTest {
    @Test fun distinguishesInstallationFromAccountAuthorization() {
        assertEquals(WeChatStatus.NeedsImport, WeChatAccountInfo(null, null).status(100))
        assertEquals(WeChatStatus.Ready, WeChatAccountInfo("WeAppDev", null).status(100))
        assertEquals(WeChatStatus.Expired, WeChatAccountInfo("WeAppDev", 100).status(100))
        assertEquals(WeChatStatus.Connected, WeChatAccountInfo("WeAppDev", 101).status(100))
    }

    @Test fun removingRuntimeDoesNotInventAnExpiredSession() {
        assertEquals(WeChatStatus.Connected, WeChatAccountInfo(null, 101).status(100))
        assertEquals(WeChatStatus.NeedsImport, WeChatAccountInfo(null, 99).status(100))
    }

    @Test fun countdownDoesNotShowZeroBeforeTheChallengeActuallyExpires() {
        assertEquals(2L, qrSecondsLeft(2000, 999))
        assertEquals(1L, qrSecondsLeft(2000, 1000))
        assertEquals(1L, qrSecondsLeft(2000, 1999))
        assertEquals(0L, qrSecondsLeft(2000, 2000))
        assertEquals(0L, qrSecondsLeft(2000, 3000))
    }
}
