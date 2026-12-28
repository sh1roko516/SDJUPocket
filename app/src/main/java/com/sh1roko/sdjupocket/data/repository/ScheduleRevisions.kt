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

    fun record(keys: Set<String>, restored: Boolean = false): ScheduleRevisions {
        val next = Change(version + 1, restored)
        return ScheduleRevisions(next.version, latest + keys.associateWith { next })
    }

    companion object {
        val Empty = ScheduleRevisions(0L, emptyMap())
    }
}
