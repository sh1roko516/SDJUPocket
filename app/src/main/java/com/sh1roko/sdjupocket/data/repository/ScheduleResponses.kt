package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.SchoolScheduleDocument

/** Share only immutable parsed indexes. Each consumer reads its own source, verifies
 * ownership and freshness, and projects its current rules independently. */
internal class ScheduleResponses(private val parse: (String, AcademicTerm) -> ScheduleIndex) {
    private class Snapshot(val account: Long, val term: AcademicTerm, val payload: String, val index: Lazy<ScheduleIndex>)
    private var recent = emptyList<Snapshot>()

    fun read(account: Long, term: AcademicTerm, raw: String): ScheduleIndex {
        if (account < 0 || raw.length > MAX_CHARS) return parse(raw, term)
        // Compare the full payload. An import may replace a term at the same timestamp.
        val entry = synchronized(this) {
            recent.firstOrNull { it.account == account && it.term == term && it.payload == raw }
                ?: Snapshot(account, term, raw, lazy { parse(raw, term) }).also(::remember)
        }
        // Parsing (including a concurrent first read) never blocks logout or invalidation.
        return entry.index.value
    }

    /** The network adapter already computed the index. Reuse it on the next offline read. */
    @Synchronized fun publish(account: Long, document: SchoolScheduleDocument) {
        if (account >= 0 && document.payload.length <= MAX_CHARS) {
            remember(Snapshot(account, document.term, document.payload, lazyOf(document.index)))
        }
    }

    private fun remember(next: Snapshot) {
        // The reminder service may need both semesters on the boundary.
        recent = listOfNotNull(next, recent.firstOrNull { it.account == next.account && it.term != next.term })
    }

    @Synchronized fun clear() { recent = emptyList() }

    private companion object {
        const val MAX_CHARS = 512 * 1024
    }
}
