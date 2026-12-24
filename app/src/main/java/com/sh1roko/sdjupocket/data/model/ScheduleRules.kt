package com.sh1roko.sdjupocket.data.model

import java.time.LocalDate
import java.util.UUID

enum class RuleKind { Add, Hide, Edit }

/** A zero weekday selects every occurrence of the original name in this semester. */
data class ScheduleRule(
    val kind: RuleKind,
    val target: String = "",
    val weekday: Int = 0,
    val slot: Int = 0,
    val span: Int = 1,
    val weeks: Set<Int> = emptySet(),
    val name: String = "",
    val place: String? = null,
    val teacher: String = "",
    val note: String = "",
    val enabled: Boolean = true,
    val term: String = Semester.Legacy.firstMonday.toString(),
    val customId: String = if (kind == RuleKind.Add) UUID.randomUUID().toString() else "",
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val wholeCourse get() = weekday == 0
    val id: String get() = if (kind == RuleKind.Add) "$term/add/$customId"
        else "$term/${kind.name}/$weekday/$slot/${weeks.singleOrNull() ?: 0}/$target"

    fun validate() {
        require(updatedAt > 0 && LocalDate.parse(term).dayOfWeek.value == 1)
        require(target.length <= 512 && name.length <= 512 && (place?.length ?: 0) <= 512)
        require(teacher.length <= 80 && note.length <= 500)
        require(weeks.all { it in 1..60 })
        if (wholeCourse) {
            require(kind != RuleKind.Add && weeks.isEmpty() && slot == 0 && span == 1)
        } else {
            require(weekday in 1..7 && slot in 1..5 && span in 1..(6 - slot))
            require(weeks.isNotEmpty() && (kind == RuleKind.Add || weeks.size == 1))
        }
        if (kind == RuleKind.Add) {
            require(target.isEmpty() && UUID.fromString(customId).toString() == customId)
        } else require(target.isNotBlank() && customId.isEmpty())
        if (kind == RuleKind.Add) require(name.isNotBlank())
    }

    companion object {
        fun forCourse(entry: ScheduleEntry, kind: RuleKind, whole: Boolean): ScheduleRule {
            val date = LocalDate.parse(entry.date)
            return ScheduleRule(
                kind, target = entry.originalName,
                term = Semester.startOf(date, entry.weekIndex).toString(),
                weekday = if (whole) 0 else date.dayOfWeek.value,
                slot = if (whole) 0 else entry.slot,
                span = if (whole) 1 else entry.span,
                weeks = if (whole) emptySet() else setOf(entry.weekIndex),
            )
        }
    }
}

/** Built only when rules change. Keep the original schedule and its per-day lazy expansion intact. */
class ScheduleRules(rules: List<ScheduleRule>, private val semester: Semester = Semester.Legacy) {
    val items = rules.filter { it.term == semester.firstMonday.toString() }
    private val enabled = items.filter { it.enabled }
    private val changes = enabled.filter { it.kind != RuleKind.Add }.groupBy { it.target }
    private val additions = enabled.filter { it.kind == RuleKind.Add }.groupBy { it.weekday }
    val lastWeek = additions.values.flatten().maxOfOrNull { it.weeks.max() } ?: 0

    fun entriesOn(index: ScheduleIndex, date: LocalDate): List<ScheduleEntry> {
        val raw = index.entriesOn(date.toString())
        val week = semester.weekOf(date)
        if (index.semester.firstMonday != semester.firstMonday || enabled.isEmpty() || week !in 1..maxOf(index.totalWeeks, lastWeek)) return raw
        val day = date.dayOfWeek.value
        val result = raw.mapNotNullTo(mutableListOf()) { entry ->
            val candidates = changes[entry.name] ?: return@mapNotNullTo entry
            val applies = candidates.filter { it.wholeCourse ||
                (it.weekday == day && it.slot == entry.slot && week in it.weeks) }
            if (applies.any { it.kind == RuleKind.Hide }) return@mapNotNullTo null
            if (applies.isEmpty()) return@mapNotNullTo entry
            // A one-off room change should not undo a semester-wide rename or teacher.
            val once = applies.firstOrNull { !it.wholeCourse }
            val all = applies.firstOrNull { it.wholeCourse }
            entry.copy(
                name = once?.name.orEmpty().ifBlank { all?.name.orEmpty().ifBlank { entry.name } },
                place = once?.place ?: all?.place ?: entry.place,
                teacher = once?.teacher.orEmpty().ifBlank { all?.teacher.orEmpty() },
                note = once?.note.orEmpty().ifBlank { all?.note.orEmpty() },
            )
        }
        for (rule in additions[day].orEmpty()) {
            if (week !in rule.weeks) continue
            val slots = ScheduleEntry.TIME_SLOTS
            result += ScheduleEntry(
                date.toString(), rule.name, rule.place.orEmpty(), slots[rule.slot - 1].first,
                slots[rule.slot + rule.span - 2].second, week, rule.slot, rule.span,
                teacher = rule.teacher, note = rule.note, customId = rule.customId,
            )
        }
        return result.sortedWith(compareBy({ it.slot }, { it.startTime }))
    }

    companion object {
        val Empty = ScheduleRules(emptyList())
    }
}
