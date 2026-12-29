package com.sh1roko.sdjupocket.contracts.station

import kotlinx.coroutines.flow.StateFlow

/** Only an aggregate can leave the host's parcel reader. No codes, addresses or account IDs. */
sealed interface StationSummary {
    data class Ready(val count: Int, val limited: Boolean) : StationSummary {
        init { require(isValid(count, limited)) }

        companion object {
            const val MAX_COUNT = 100

            fun isValid(count: Int, limited: Boolean) = count in 0..MAX_COUNT && (!limited || count == MAX_COUNT)
        }
    }

    data object LoginRequired : StationSummary
    data object Unavailable : StationSummary
}

fun interface StationClock {
    /** Monotonic elapsed milliseconds, including sleep. */
    fun nowMillis(): Long
}

/** Use identity for timer and claim checks. An empty snapshot can still have a reader in flight. */
class StationSnapshot(
    val summary: StationSummary?,
    val expiresAt: Long,
    val loading: Boolean,
    /** Changes only when a submission may have altered the list, never on reads or timer expiry. */
    val parcelRevision: Long,
)

interface StationUpdate {
    val current: Boolean

    /** Only the first completion of the latest live query can publish. */
    fun complete(summary: StationSummary): Boolean

    /** Release this reader on disposal without disturbing a more recent query. */
    fun abandon()
}

interface StationService {
    val state: StateFlow<StationSnapshot>

    /** Supersede previous queries while keeping the last visible result. */
    fun begin(): StationUpdate

    /** Only the first visible host claiming this exact idle, empty snapshot may start a query. */
    fun tryBegin(expected: StationSnapshot): StationUpdate?

    /** A manual refresh retires all tickets and emits a new empty snapshot, even if already empty. */
    fun invalidate(parcelsChanged: Boolean = false)

    /** An old timer cannot clear a newer result or cancel an in-flight refresh. */
    fun evictExpired(expected: StationSnapshot)
}
