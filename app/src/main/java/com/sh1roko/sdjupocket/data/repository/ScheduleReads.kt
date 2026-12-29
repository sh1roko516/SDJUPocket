package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow

/** Per signed-in reader, keyed by term and revision. The loader never runs under the map lock. */
internal class ScheduleReads<K, V>(private val limit: Int) {
    private val recent = LinkedHashMap<K, Lazy<V>>(limit, 0.75f, true)

    fun get(key: K, load: () -> V): V {
        val slot = synchronized(recent) {
            recent.getOrPut(key) { lazy(load) }.also {
                if (recent.size > limit) recent.remove(recent.keys.first())
            }
        }
        // A temporary read error or absent row must not poison later reads of this version.
        try {
            return slot.value
        } finally {
            if (!slot.isInitialized() || slot.value == null) synchronized(recent) {
                if (recent[key] === slot) recent.remove(key)
            }
        }
    }
}

/** Reading a local selection and its document can span a restore in another window.
 * Retry only the affected semester, including failures decoding a row which was replaced. */
internal suspend inline fun <T> StateFlow<ScheduleRevisions>.readTerm(term: AcademicTerm, read: () -> T): T {
    val context = currentCoroutineContext()
    while (true) {
        context.ensureActive()
        val version = value[term]
        val result = try {
            read()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (version === value[term]) throw error
            continue
        }
        if (version === value[term]) return result
    }
}
