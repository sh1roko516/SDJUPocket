package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * StateFlow conflates updates. Remember the last change of each term so a simultaneous
 * publication for another semester cannot hide it. No course contents or account IDs here.
 */
internal class ScheduleRevisions private constructor(
    private val scope: Any,
    val version: Long,
    private val latest: Map<String, Change>,
) {
    class Change(val version: Long, val restored: Boolean)

    operator fun get(term: AcademicTerm): Change? = latest[term.key]

    fun changedSince(previous: ScheduleRevisions, term: AcademicTerm) =
        scope !== previous.scope || this[term] !== previous[term]

    /** Carry the caller's selection across dispatcher/service boundaries without exposing it to the school. */
    class Issued(
        private val seen: ScheduleRevisions,
        val automatic: Boolean = false,
    ) : AbstractCoroutineContextElement(Key) {
        fun current(latest: ScheduleRevisions, term: AcademicTerm) = !latest.changedSince(seen, term)

        companion object Key : CoroutineContext.Key<Issued>
    }

    /** One per page and signed-in window. Explicit refreshes never go through this guard. */
    class RestoredTerms {
        private val shown = mutableMapOf<AcademicTerm, Change>()

        // Looking up a semester can suspend or be cancelled. Only a published local
        // snapshot consumes this window's protection against an automatic refresh.
        @Synchronized fun pending(changes: ScheduleRevisions, term: AcademicTerm): Boolean {
            val restored = changes[term]?.takeIf { it.restored } ?: return false
            return shown[term] !== restored
        }

        @Synchronized fun markShown(changes: ScheduleRevisions, term: AcademicTerm) {
            val restore = changes[term]?.takeIf { it.restored } ?: return
            shown[term] = restore
        }
    }

    fun record(keys: Set<String>, restored: Boolean = false): ScheduleRevisions {
        val next = Change(version + 1, restored)
        return ScheduleRevisions(scope, next.version, latest + keys.associateWith { next })
    }

    companion object {
        val Empty = start()

        // Identical term keys and even two empty histories must differ across school visits.
        fun start() = ScheduleRevisions(Any(), 0L, emptyMap())
    }
}
