package com.sh1roko.sdjupocket.data.repository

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
