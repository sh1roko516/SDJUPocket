package com.sh1roko.sdjupocket.data.runtime

import com.sh1roko.sdjupocket.data.local.ElecTokenStore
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
