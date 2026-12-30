package com.sh1roko.sdjupocket.platform.api

import java.util.Collections

data class ProviderValue<K : Any, V : Any>(val id: K, val value: V)

/** One observation per contributing source. The first has display priority, never exclusive ownership. */
class ProviderRow<K : Any, V : Any> internal constructor(values: LinkedHashMap<K, V>) {
    val originals: Map<K, V> = Collections.unmodifiableMap(values)
    val preferred = values.entries.first().let { ProviderValue(it.key, it.value) }
}

/** Ordered identities only. Scope, availability, IO, retries and the meaning of equality belong to the caller. */
class ProviderPlan<K : Any>(order: List<K>) {
    val order: List<K> = Collections.unmodifiableList(ArrayList(order))

    init {
        require(this.order.isNotEmpty()) { "请至少选择一个数据源" }
        require(this.order.toSet().size == this.order.size) { "数据源不能重复" }
    }

    /** Only an explicit null permits the next read. Errors and cancellation propagate. */
    inline fun <V : Any> firstAvailable(read: (K) -> V?): ProviderValue<K, V>? {
        for (id in order) read(id)?.let { return ProviderValue(id, it) }
        return null
    }

    /** Merge one bounded window. Match the nth occurrence across sources, never collapse repeats within one. */
    fun <V : Any, I : Any> merge(read: (K) -> Iterable<V>, identity: (V) -> I): List<ProviderRow<K, V>> {
        val rows = linkedMapOf<Pair<I, Int>, LinkedHashMap<K, V>>()
        for (id in order) {
            val seen = hashMapOf<I, Int>()
            for (value in read(id)) {
                val key = identity(value)
                val ordinal = seen[key] ?: 0
                seen[key] = ordinal + 1
                rows.getOrPut(key to ordinal) { linkedMapOf() }[id] = value
            }
        }
        return rows.values.map { ProviderRow(it) }
    }
}

/** Mark both sides of every overlapping half-open interval in O(n log n), retaining caller order. */
fun <V, T : Comparable<T>> List<V>.overlapFlags(start: (V) -> T, end: (V) -> T): BooleanArray {
    val flags = BooleanArray(size)
    var longest = -1
    for (i in indices.sortedBy { start(this[it]) }) {
        if (end(this[i]) <= start(this[i])) continue
        if (longest >= 0 && start(this[i]) < end(this[longest])) {
            flags[longest] = true
            flags[i] = true
        }
        if (longest < 0 || end(this[i]) > end(this[longest])) longest = i
    }
    return flags
}
