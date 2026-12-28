package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.AcademicTerm

/**
 * StateFlow conflates updates. Remember the last change of each term so a simultaneous
 * publication for another semester cannot hide it. No course contents or account IDs here.
 */
internal class ScheduleRevisions private constructor(
    val version: Long,
    private val latest: Map<String, Change>,
) {
    class Change(val version: Long, val restored: Boolean)

    operator fun get(term: AcademicTerm): Change? = latest[term.key]

    fun changedSince(previous: ScheduleRevisions, term: AcademicTerm) = this[term] !== previous[term]

    /** One per entry point and account activation. Explicit refreshes never go through this guard. */
    class RestoredTerms {
        private val shown = mutableMapOf<AcademicTerm, Change>()

        @Synchronized fun firstView(changes: ScheduleRevisions, term: AcademicTerm): Boolean {
            val restored = changes[term]?.takeIf { it.restored } ?: return false
            return shown.put(term, restored) !== restored
        }
    }

    fun record(keys: Set<String>, restored: Boolean = false): ScheduleRevisions {
        val next = Change(version + 1, restored)
        return ScheduleRevisions(next.version, latest + keys.associateWith { next })
    }

    companion object {
        val Empty = ScheduleRevisions(0L, emptyMap())
    }
}
