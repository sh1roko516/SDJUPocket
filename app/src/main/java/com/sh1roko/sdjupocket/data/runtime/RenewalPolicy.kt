package com.sh1roko.sdjupocket.data.runtime

/** Shared renewal schedule and account-bound expiry rules. */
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

    /** A successful sweep alone does not count if a fresh token was required. */
    suspend fun renewIfCurrent(
        current: () -> Boolean,
        refreshToken: Boolean,
        sweep: suspend () -> Boolean,
        refresh: suspend () -> Boolean,
    ): Boolean {
        if (!current()) return false
        val swept = sweep()
        if (!current()) return false
        val renewed = if (refreshToken) refresh() else swept
        return renewed && current()
    }

    fun needsTokenRefresh(expiresAtMillis: Long, now: Long = System.currentTimeMillis()): Boolean =
        expiresAtMillis <= now || expiresAtMillis - now < MIN_TOKEN_REMAINING_MS
}
