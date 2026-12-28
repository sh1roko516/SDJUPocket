package com.sh1roko.sdjupocket.data.session

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A round starts before fetching the lists. Only overlapping rounds of one binding can share a result. */
internal class StudyRenewalGate {
    private val mutex = Mutex()
    private class Attempt(val revision: Long, val success: Boolean)
    @Volatile private var last: Attempt? = null

    fun forRound(revision: Long, renew: suspend () -> Boolean): suspend () -> Boolean {
        val before = last
        return {
            mutex.withLock {
                val completed = last
                if (completed != null && completed !== before && completed.revision == revision) {
                    completed.success
                } else {
                    // Include course verification, publication and failure handling in the same lease.
                    renew().also { last = Attempt(revision, it) }
                }
            }
        }
    }
}
