package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.selects.select

/**
 * One table per account activation. A memory entry identifies both the semester and its current
 * source/restore generation. A replacement can start immediately while the old call unwinds.
 */
internal class ScheduleRefreshes(
    private val scope: CoroutineScope,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private class Flight(val work: Deferred<ScheduleLoadResult?>) {
        var readers = 0
    }

    private val active = mutableMapOf<ScheduleMemory.Entry, Flight>()
    private class Published(val result: ScheduleLoadResult, val at: Long)
    // Only a foreground hand-off between the overview and week page may skip a request.
    // The key retires with the source. At most the two boundary terms are retained here.
    private val recent = linkedMapOf<ScheduleMemory.Entry, Published>()

    private fun start(entry: ScheduleMemory.Entry, refresh: suspend () -> ScheduleLoadResult?): Flight {
        recent.remove(entry)
        return Flight(scope.async(start = CoroutineStart.LAZY) {
            if (!entry.current) return@async null
            val result = refresh()
            if (result != null && !result.fromCache && result.error == null) synchronized(active) {
                if (entry.current && active[entry]?.work === coroutineContext.job) {
                    recent[entry] = Published(result, nanoTime())
                    if (recent.size > 2) recent.remove(recent.keys.first())
                }
            }
            result
        }).also { active[entry] = it }
    }

    suspend fun load(
        entry: ScheduleMemory.Entry,
        automatic: Boolean = false,
        refresh: suspend () -> ScheduleLoadResult?,
    ): ScheduleLoadResult? {
        currentCoroutineContext().ensureActive()
        val flight = synchronized(active) {
            if (!entry.current) return null
            val running = active[entry]?.takeUnless { it.work.isCompleted || it.work.isCancelled }
            if (running == null && automatic) {
                val saved = recent[entry]
                if (saved != null && nanoTime() - saved.at in 0L until HANDOFF_NANOS) return saved.result
            }
            (running ?: start(entry, refresh)).also { it.readers++ }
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

    private companion object {
        const val HANDOFF_NANOS = 30_000_000_000L
    }
}
