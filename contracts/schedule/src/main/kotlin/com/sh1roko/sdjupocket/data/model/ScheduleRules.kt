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

    fun validate(calendar: SchoolCalendar = SchoolCalendar.Legacy) = validateSlots(calendar.slots.size)

    /** School-scoped storage can check its envelope before the matching adapter is bound. */
    fun validateSlots(slotCount: Int) {
        require(slotCount in 1..16)
        require(updatedAt > 0 && LocalDate.parse(term).dayOfWeek.value == 1)
        require(target.length <= 512 && name.length <= 512 && (place?.length ?: 0) <= 512)
        require(teacher.length <= 80 && note.length <= 500)
        require(weeks.all { it in 1..60 })
        if (wholeCourse) {
            require(kind != RuleKind.Add && weeks.isEmpty() && slot == 0 && span == 1)
        } else {
            require(weekday in 1..7 && slot in 1..slotCount && span in 1..(slotCount + 1 - slot))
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
class ScheduleRules(
    rules: List<ScheduleRule>,
    private val semester: Semester = Semester.Legacy,
    private val calendar: SchoolCalendar = SchoolCalendar.Legacy,
    val merged: MergedSchedule? = null,
) {
    private class Day {
        val additions = mutableListOf<ScheduleRule>()
        val changes = mutableMapOf<Int, MutableMap<String, ScheduleRule>>()
    }

    val items = buildList {
        val term = semester.firstMonday.toString()
        for (rule in rules) if (rule.term == term) add(rule.copy(weeks = buildSet { addAll(rule.weeks) }))
    }
    private val whole = mutableMapOf<String, ScheduleRule>()
    private val days = mutableMapOf<LocalDate, Day>()
    val lastWeek: Int

    init {
        var last = 0
        for (rule in items) {
            if (!rule.enabled) continue
            if (!rule.wholeCourse && (rule.slot !in 1..calendar.slots.size ||
                    rule.span !in 1..(calendar.slots.size + 1 - rule.slot))) continue
            if (rule.wholeCourse) {
                whole.record(rule)
                continue
            }
            for (week in rule.weeks) {
                val date = semester.mondayOf(week).plusDays(rule.weekday - 1L)
                val day = days.getOrPut(date) { Day() }
                if (rule.kind == RuleKind.Add) {
                    day.additions.add(rule)
                    last = maxOf(last, week)
                } else day.changes.getOrPut(rule.slot) { mutableMapOf() }.record(rule)
            }
        }
        lastWeek = merged?.lastWeek ?: last
    }

    // The first edit wins within each scope, but a hide always takes precedence.
    private fun MutableMap<String, ScheduleRule>.record(rule: ScheduleRule) {
        if (rule.kind == RuleKind.Hide || rule.target !in this) put(rule.target, rule)
    }

    /** The calendar only needs membership. Edits never change a lesson's slot or week. */
    fun lessonCount(index: ScheduleIndex, date: LocalDate): Int {
        merged?.let { return it.mergedOn(date).size }
        val week = index.semester.weekOf(date)
        val key = date.toString()
        if (index.semester.firstMonday != semester.firstMonday || week !in 1..maxOf(index.totalWeeks, lastWeek)) {
            return index.countOn(key, week)
        }
        val day = days[date]
        val added = day?.additions?.size ?: 0
        if (whole.isEmpty() && day?.changes.isNullOrEmpty()) return added + index.countOn(key, week)
        return added + index.countOn(key, week) { name, slot ->
            whole[name]?.kind == RuleKind.Hide || day?.changes?.get(slot)?.get(name)?.kind == RuleKind.Hide
        }
    }

    fun entriesOn(index: ScheduleIndex, date: LocalDate): List<ScheduleEntry> {
        merged?.let { return it.mergedOn(date).map(MergedLesson::entry) }
        val key = date.toString()
        val raw = index.entriesOn(key)
        val day = days[date]
        if (index.semester.firstMonday != semester.firstMonday || (day == null && whole.isEmpty())) return raw
        val week = semester.weekOf(date)
        if (week !in 1..maxOf(index.totalWeeks, lastWeek)) return raw
        val result = raw.mapNotNullTo(mutableListOf()) { entry ->
            val once = day?.changes?.get(entry.slot)?.get(entry.name)
            val all = whole[entry.name]
            if (once == null && all == null) return@mapNotNullTo entry
            if (once?.kind == RuleKind.Hide || all?.kind == RuleKind.Hide) return@mapNotNullTo null
            // A one-off room change should not undo a semester-wide rename or teacher.
            entry.copy(
                name = once?.name.orEmpty().ifBlank { all?.name.orEmpty().ifBlank { entry.name } },
                place = once?.place ?: all?.place ?: entry.place,
                teacher = once?.teacher.orEmpty().ifBlank { all?.teacher.orEmpty() },
                note = once?.note.orEmpty().ifBlank { all?.note.orEmpty() },
            )
        }
        if (day?.additions.isNullOrEmpty()) return result
        for (rule in day.additions) {
            val slots = calendar.slots
            result += ScheduleEntry(
                key, rule.name, rule.place.orEmpty(), slots[rule.slot - 1].first,
                slots[rule.slot + rule.span - 2].second, week, rule.slot, rule.span,
                teacher = rule.teacher, note = rule.note, customId = rule.customId,
            )
        }
        result.sortWith(compareBy({ it.slot }, { it.startTime }))
        return result
    }

    companion object {
        val Empty = ScheduleRules(emptyList())
    }
}
