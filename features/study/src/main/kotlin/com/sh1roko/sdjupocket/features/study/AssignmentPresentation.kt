package com.sh1roko.sdjupocket.features.study

import com.sh1roko.sdjupocket.contracts.study.StudyAssignment
import java.text.Collator
import java.time.Instant
import java.util.Locale

enum class AssignmentOrder { Urgency, Course }

class AssignmentRow internal constructor(val key: Long, val value: StudyAssignment)

/** Sort once per source and order. Time changes only affect membership. */
class AssignmentRows(assignments: List<StudyAssignment>, private val order: AssignmentOrder) {
    private val sorted = buildList<AssignmentRow>(assignments.size) {
        // Number duplicates and hash collisions before sorting or filtering. Never put raw IDs in saved keys.
        val occurrences = HashMap<Int, Int>()
        for (item in assignments) {
            val hash = item.hashCode()
            val occurrence = occurrences[hash] ?: 0
            occurrences[hash] = occurrence + 1
            add(AssignmentRow((hash.toLong() shl 32) or occurrence.toLong(), item))
        }
        val byUrgency = compareBy<AssignmentRow> { it.value.deadline }
        val collator by lazy(LazyThreadSafetyMode.NONE) { Collator.getInstance(Locale.SIMPLIFIED_CHINESE) }
        val byCourse = Comparator<AssignmentRow> { a, b ->
            if (a.value.course == b.value.course) 0 else collator.compare(a.value.course, b.value.course)
        }
        val comparator = when (order) {
            AssignmentOrder.Urgency -> byUrgency.then(byCourse)
            AssignmentOrder.Course -> byCourse.then(byUrgency)
        }
        sortWith(comparator.thenBy { it.value.title })
    }

    // Both bounds matter when a clock correction brings an assignment back.
    private var from: Instant? = null
    private var until: Instant? = null
    private var rows: List<AssignmentRow>? = null

    @Synchronized
    fun at(now: Instant): List<AssignmentRow> {
        rows?.let {
            if (from?.isAfter(now) != true && until?.isAfter(now) != false) return it
        }
        val pending = when (order) {
            AssignmentOrder.Urgency -> dueSuffix(now)
            AssignmentOrder.Course -> dueAcrossCourses(now)
        }
        rows = pending
        return pending
    }

    // All expired rows form one prefix, including ties at the current instant.
    private fun dueSuffix(now: Instant): List<AssignmentRow> {
        var low = 0
        var high = sorted.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (sorted[mid].value.isDue(now)) high = mid else low = mid + 1
        }
        from = sorted.getOrNull(low - 1)?.value?.deadline
        until = sorted.getOrNull(low)?.value?.deadline
        return if (low == 0) sorted else sorted.subList(low, sorted.size)
    }

    private fun dueAcrossCourses(now: Instant): List<AssignmentRow> {
        from = null
        until = null
        return buildList {
            for (row in sorted) {
                val deadline = row.value.deadline
                if (row.value.isDue(now)) {
                    add(row)
                    if (until?.isAfter(deadline) != false) until = deadline
                } else if (from?.isBefore(deadline) != false) from = deadline
            }
        }
    }
}

class AssignmentSummary internal constructor(
    val pendingCount: Int,
    val urgentCount: Int,
    val nearest: List<StudyAssignment>,
)

/** One pass, retaining only the requested preview. Equal deadlines keep their source order. */
fun assignmentSummary(
    assignments: Iterable<StudyAssignment>,
    now: Instant,
    limit: Int = 1,
): AssignmentSummary {
    require(limit == 1 || limit == 3)
    var pending = 0
    var urgent = 0
    val nearest = buildList<StudyAssignment>(limit) {
        for (item in assignments) {
            if (!item.isDue(now)) continue
            pending++
            if (item.isUrgent(now)) urgent++
            if (size == limit) {
                if (item.deadline >= last().deadline) continue
                removeAt(lastIndex)
            }
            var index = size
            while (index > 0 && item.deadline < this[index - 1].deadline) index--
            add(index, item)
        }
    }
    return AssignmentSummary(pending, urgent, nearest)
}
