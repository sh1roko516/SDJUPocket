package com.sh1roko.sdjupocket.data.runtime

import com.sh1roko.sdjupocket.data.local.ElecTokenStore

/**
 * Scheduling and refresh rules for the background runtime renewal.
 *
 * WeAppDev 2.x keeps its own WMPF session warm with a persisted JobScheduler entry
 * (`SessionRenewScheduler`: period 2_700_000 ms = 45 min, flex 10 min, network required) that
 * calls its Rust session sweep. 2.4.0 performs that sweep with the account channel and
 * falls back across enabled login channels when relogin is needed. The imported runtime
 * cannot run the upstream components, so this app runs the equivalent work from its own
 * spoofed runtime process with the same interval.
 */
internal object RenewalPolicy {
    /** Mirrors WeAppDev's session renewal period (45 minutes). */
    const val PERIOD_MS = 45L * 60L * 1000L
    const val FLEX_MS = 10L * 60L * 1000L

    /** Renew the electricity token once it has less than this much time left. */
    const val MIN_TOKEN_REMAINING_MS = 30L * 60L * 1000L

    /** Ignore connectivity-triggered renewals that arrive back to back. */
    const val NETWORK_DEBOUNCE_MS = 30L * 1000L

    const val PERIODIC_JOB_ID = 81001
    const val ON_DEMAND_JOB_ID = 81002

    fun eligible(loggedIn: Boolean, runtimePresent: Boolean, authorizedAccount: String, activeAccount: String): Boolean =
        loggedIn && runtimePresent && authorizedAccount.isNotBlank() && authorizedAccount == activeAccount

    fun needsTokenRefresh(
        status: ElecTokenStore.TokenStatus,
        expiresAtMillis: Long,
        now: Long = System.currentTimeMillis(),
    ): Boolean = when (status) {
        ElecTokenStore.TokenStatus.VALID -> expiresAtMillis - now < MIN_TOKEN_REMAINING_MS
        else -> true
    }
}
