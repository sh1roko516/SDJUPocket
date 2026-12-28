package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred

/** Each restore retires only the affected term. Publish and retire under the account commit gate. */
internal class ScheduleMemory {
    private val entries = ConcurrentHashMap<Pair<String, String>, Entry>()

    /** Offline readers may reuse a published document, but must never migrate or publish one. */
    fun peek(owner: String, term: String) = entries[owner to term]?.cached()

    fun entry(owner: String, term: String): Entry {
        val key = owner to term
        return entries.getOrPut(key) { Entry(key) }
    }

    fun invalidate(owner: String, terms: Set<String>, publishChange: () -> Unit = {}) {
        val retired = terms.mapNotNull { entries.remove(owner to it) }
        // Readers woken below must already see the new local snapshot version.
        publishChange()
        retired.forEach { it.retire() }
    }

    fun clear() = entries.clear()

    inner class Entry(private val key: Pair<String, String>) {
        @Volatile private var value: ScheduleLoadResult? = null
        private val retired = CompletableDeferred<Unit>()
        val onRetired get() = retired.onAwait
        fun retire() { retired.complete(Unit) }
        val current get() = entries[key] === this
        fun cached() = value?.copy(fromCache = true)

        fun publish(result: ScheduleLoadResult, persist: () -> Unit): ScheduleLoadResult? {
            if (!current) return null
            if (result.fromCache) cached()?.let { return it }
            persist()
            value = result
            return result
        }
    }
}
