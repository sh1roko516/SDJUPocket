package com.sh1roko.sdjupocket.data.runtime

import com.sh1roko.sdjupocket.data.local.ElecTokenStore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenewalPolicyTest {
    @Test fun renewalRequiresRuntimeSessionAccountAndRuntime() {
        assertTrue(RenewalPolicy.eligible(loggedIn = true, runtimePresent = true, authorizedAccount = "261003710230"))
        assertFalse(RenewalPolicy.eligible(loggedIn = false, runtimePresent = true, authorizedAccount = "261003710230"))
        assertFalse(RenewalPolicy.eligible(loggedIn = true, runtimePresent = false, authorizedAccount = "261003710230"))
        assertFalse(RenewalPolicy.eligible(loggedIn = true, runtimePresent = true, authorizedAccount = ""))
    }

    @Test fun refreshesTokenOnlyWhenExpiredOrCloseToExpiry() {
        val now = 1_000_000_000_000L
        val hour = 60L * 60L * 1000L
        assertTrue(
            RenewalPolicy.needsTokenRefresh(
                ElecTokenStore.TokenStatus.VALID, expiresAtMillis = now + 10L * 60L * 1000L, now = now,
            ),
        )
        assertFalse(
            RenewalPolicy.needsTokenRefresh(
                ElecTokenStore.TokenStatus.VALID, expiresAtMillis = now + 2L * hour, now = now,
            ),
        )
        assertTrue(RenewalPolicy.needsTokenRefresh(ElecTokenStore.TokenStatus.EXPIRED, 0L, now))
        assertTrue(RenewalPolicy.needsTokenRefresh(ElecTokenStore.TokenStatus.MISSING, 0L, now))
    }

    @Test fun keepsWeappdevRenewalCadence() {
        assertTrue(RenewalPolicy.PERIOD_MS in 15L * 60L * 1000L..60L * 60L * 1000L)
        assertTrue(RenewalPolicy.FLEX_MS < RenewalPolicy.PERIOD_MS)
        assertTrue(RenewalPolicy.MIN_TOKEN_REMAINING_MS < RenewalPolicy.PERIOD_MS)
    }
}
