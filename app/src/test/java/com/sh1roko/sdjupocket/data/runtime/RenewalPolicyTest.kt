package com.sh1roko.sdjupocket.data.runtime

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenewalPolicyTest {
    @Test fun renewalRequiresRuntimeSessionAccountAndRuntime() {
        assertTrue(RenewalPolicy.eligible(true, true, "a", "a"))
        assertFalse(RenewalPolicy.eligible(false, true, "a", "a"))
        assertFalse(RenewalPolicy.eligible(true, false, "a", "a"))
        assertFalse(RenewalPolicy.eligible(true, true, "", ""))
        assertFalse(RenewalPolicy.eligible(true, true, "a", "b"))
    }

    @Test fun refreshesTokenOnlyWhenExpiredOrCloseToExpiry() {
        val now = 1_000_000_000_000L
        val hour = 60L * 60L * 1000L
        assertTrue(
            RenewalPolicy.needsTokenRefresh(
                expiresAtMillis = now + 10L * 60L * 1000L, now = now,
            ),
        )
        assertFalse(
            RenewalPolicy.needsTokenRefresh(
                expiresAtMillis = now + 2L * hour, now = now,
            ),
        )
        assertTrue(RenewalPolicy.needsTokenRefresh(0L, now))
        assertTrue(RenewalPolicy.needsTokenRefresh(now, now))
        assertFalse(RenewalPolicy.needsTokenRefresh(now + RenewalPolicy.MIN_TOKEN_REMAINING_MS, now))
    }

    @Test fun failedRenewalCannotRecordSuccess() = runBlocking {
        assertFalse(RenewalPolicy.renewIfCurrent({ true }, false, { false }) { error("token still valid") })
        assertFalse(RenewalPolicy.renewIfCurrent({ true }, true, { true }) { false })
        assertTrue(RenewalPolicy.renewIfCurrent({ true }, true, { false }) { true })
        assertTrue(RenewalPolicy.renewIfCurrent({ true }, false, { true }) { error("token still valid") })
    }

    @Test fun logoutOrStopInvalidatesEachStageOfRenewal() = runBlocking {
        var current = false
        assertFalse(RenewalPolicy.renewIfCurrent({ current }, true, { error("stopped") }) { error("stopped") })
        current = true
        assertFalse(RenewalPolicy.renewIfCurrent({ current }, true, { current = false; true }) { error("logged out") })
        current = true
        assertFalse(RenewalPolicy.renewIfCurrent({ current }, true, { true }) { current = false; true })
    }

    @Test fun keepsWeappdevRenewalCadence() {
        assertTrue(RenewalPolicy.PERIOD_MS in 15L * 60L * 1000L..60L * 60L * 1000L)
        assertTrue(RenewalPolicy.FLEX_MS < RenewalPolicy.PERIOD_MS)
        assertTrue(RenewalPolicy.MIN_TOKEN_REMAINING_MS < RenewalPolicy.PERIOD_MS)
    }
}
