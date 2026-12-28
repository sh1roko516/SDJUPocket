package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.selects.select

/**
 * One table per account activation. A memory entry identifies both the semester and its current
 * source/restore generation. A replacement can start immediately while the old call unwinds.
 */
internal class ScheduleRefreshes(private val scope: CoroutineScope) {
    private class Flight(val work: Deferred<ScheduleLoadResult?>) {
        var readers = 0
    }

    private val active = mutableMapOf<ScheduleMemory.Entry, Flight>()

    suspend fun load(
        entry: ScheduleMemory.Entry,
        refresh: suspend () -> ScheduleLoadResult?,
    ): ScheduleLoadResult? {
        currentCoroutineContext().ensureActive()
        val flight = synchronized(active) {
            if (!entry.current) return null
            val running = active[entry]?.takeUnless { it.work.isCompleted || it.work.isCancelled }
                ?: Flight(scope.async(start = CoroutineStart.LAZY) {
                    if (entry.current) refresh() else null
                }).also { active[entry] = it }
            running.readers++
            running
        }
        return try {
            select {
                entry.onRetired { null }
                flight.work.onAwait { it }
            }
        } finally {
            // Cancellation may run a network callback. Do not run it under the registry lock.
            val last = synchronized(active) {
                flight.readers--
                if (flight.readers == 0 && active[entry] === flight) active.remove(entry)
                flight.readers == 0
            }
            if (last) flight.work.cancel()
        }
    }
}
