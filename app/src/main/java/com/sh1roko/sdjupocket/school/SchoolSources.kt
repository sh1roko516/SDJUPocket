package com.sh1roko.sdjupocket.school

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
    private val onChange: () -> Unit = {},
) {
    class Visit<T : Any> internal constructor(
        private val schools: SchoolSources<T>,
        val source: SchoolSource<T>,
        val sequence: Long,
    ) {
        val changes: StateFlow<*> get() = schools.state
        fun current() = schools.current(this)
        fun check() = schools.check(this)
        fun <R> commit(write: () -> R) = schools.commit(this, write)
    }

    private val registered = (listOf(initial) + alternatives).associateBy { it.id }.also {
        require(it.size == alternatives.size + 1) { "学校来源重复" }
    }
    @Volatile private var active = Visit(this, initial, 0L)
    private val selected = MutableStateFlow(active)
    val state = selected.asStateFlow()

    /** Resolve only known IDs and reject stale selection events, including A → B → A. */
    fun select(expected: Visit<T>, id: SchoolId): Boolean {
        val target = registered[id] ?: return false
        if (target === expected.source) return current(expected)
        if (!advance(expected, id)) return false
        announce()
        return true
    }

    /** A host can retire module admissions and change schools under the same commit guard. */
    @Synchronized
    internal fun advance(expected: Visit<T>, id: SchoolId): Boolean {
        if (active !== expected) return false
        val target = registered[id] ?: return false
        active = Visit(this, target, expected.sequence + 1L)
        return true
    }

    internal fun announce() {
        // Never resume an observer under the disk publication lock.
        selected.update { active }
        onChange()
    }

    /** Projections share a single publication and one identity, including on A → B → A. */
    fun <R : Any> project(adapter: (T) -> R) = SchoolVisits(state) {
        val visit = state.value
        SchoolVisit(visit, adapter(visit.source.adapter))
    }

    fun current(expected: Visit<*>) = active === expected

    fun check(expected: Visit<*>) {
        if (!current(expected)) throw CancellationException("学校来源已切换")
    }

    /** Last lock after the account and module. Prepare expensive work before entering it. */
    @Synchronized
    fun <R> commit(expected: Visit<*>, write: () -> R): R {
        check(expected)
        return write()
    }
}

/** A feature receives one typed adapter. It cannot change the school's other services. */
internal class SchoolVisits<T : Any>(
    val state: StateFlow<*>,
    val capture: () -> SchoolVisit<T>,
)

internal class SchoolVisit<T : Any> internal constructor(
    val key: SchoolSources.Visit<*>,
    val adapter: T,
) {
    val id get() = key.source.id
    val changes get() = key.changes
    fun current() = key.current()
    fun check() = key.check()
    fun <R> commit(write: () -> R) = key.commit(write)
}
