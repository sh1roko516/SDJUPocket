package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import java.util.concurrent.ConcurrentHashMap

/** Each restore retires only the affected term. Publish and retire under the account commit gate. */
internal class ScheduleMemory {
    private val entries = ConcurrentHashMap<Pair<String, String>, Entry>()

    fun entry(owner: String, term: String): Entry {
        val key = owner to term
        return entries.getOrPut(key) { Entry(key) }
    }

    fun invalidate(owner: String, terms: Set<String>) {
        terms.forEach { entries.remove(owner to it) }
    }

    fun clear() = entries.clear()

    inner class Entry(private val key: Pair<String, String>) {
        @Volatile private var value: ScheduleLoadResult? = null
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
