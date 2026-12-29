package com.sh1roko.sdjupocket.school

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Compiled, trusted adapters only. The durable identity is independent of their implementation. */
internal class SchoolSource<T : Any>(val id: SchoolId, val adapter: T)

/**
 * Switching away and back must never revive an old window or an in-flight request. Capture a
 * Visit before dispatch. Persist the school ID only, never the visit or a provider instance.
 */
internal class SchoolSources<T : Any>(
    initial: SchoolSource<T>,
    vararg alternatives: SchoolSource<T>,
) {
    class Visit<T : Any> internal constructor(val source: SchoolSource<T>)

    private val registered = (listOf(initial) + alternatives).associateBy { it.id }.also {
        require(it.size == alternatives.size + 1) { "学校来源重复" }
    }
    @Volatile private var active = Visit(initial)
    private val selected = MutableStateFlow(active)
    val state = selected.asStateFlow()

    /** Resolve only known IDs and reject stale selection events, including A → B → A. */
    fun select(expected: Visit<T>, id: SchoolId): Boolean {
        synchronized(this) {
            if (active !== expected) return false
            val target = registered[id] ?: return false
            if (target === expected.source) return true
            active = Visit(target)
        }
        // An observer can resume inline. Never call it under the disk publication lock or
        // notify it of an older choice if another selection meanwhile completed.
        selected.update { active }
        return true
    }

    fun check(expected: Visit<T>) {
        if (active !== expected) throw CancellationException("学校来源已切换")
    }

    /** Last lock after the account and module. Prepare expensive work before entering it. */
    @Synchronized
    fun commit(expected: Visit<T>, write: () -> Unit) {
        check(expected)
        write()
    }
}
