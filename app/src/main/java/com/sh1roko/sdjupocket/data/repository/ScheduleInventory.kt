package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.local.ScheduleRuleEdit
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin

internal data class ScheduleInventory(val revision: Long, val data: LocalSchedules, val school: ScheduleIndex?)

internal class UnreadableCalendar(val revision: Long) :
    IllegalArgumentException("本学期的本地课表损坏，请在「课表来源」中重置或从备份恢复")

internal class LocalSnapshot(
    val term: AcademicTerm,
    val version: Long,
    val revision: Long,
    val data: LocalSchedules,
) {
    val result by lazy {
        val table = when (data.active) {
            ScheduleOrigin.SCHOOL -> return@lazy null
            ScheduleOrigin.MANUAL -> checkNotNull(data.manual)
            ScheduleOrigin.ICS -> checkNotNull(data.ics)
        }
        ScheduleLoadResult(
            table.index(), revision, fromCache = true, origin = data.active,
            localRules = table.rules, sourceRevision = revision,
        )
    }
}

internal fun LocalSchedules.withRule(origin: ScheduleOrigin, edit: ScheduleRuleEdit): LocalSchedules {
    require(active == origin)
    fun LocalTimetable.applyEdit(): LocalTimetable {
        val rule = edit.resolve(rules.find { it.id == edit.id })
        require(rule == null || rule.term == semester.firstMonday.toString())
        val remaining = rules.filterNot { it.id == edit.id }
        return copy(rules = if (rule == null) remaining else listOf(rule) + remaining)
    }
    return when (origin) {
        ScheduleOrigin.SCHOOL -> error("教务规则单独保存")
        ScheduleOrigin.MANUAL -> copy(manual = checkNotNull(manual).applyEdit())
        ScheduleOrigin.ICS -> copy(ics = checkNotNull(ics).applyEdit())
    }
}
