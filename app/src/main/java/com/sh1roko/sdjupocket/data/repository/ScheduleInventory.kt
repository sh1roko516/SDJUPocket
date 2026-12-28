package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.ScheduleRule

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

internal fun LocalSchedules.withRule(origin: ScheduleOrigin, rule: ScheduleRule, remove: Boolean): LocalSchedules {
    require(active == origin)
    fun LocalTimetable.applyEdit(): LocalTimetable {
        require(rule.term == semester.firstMonday.toString())
        val remaining = rules.filterNot { it.id == rule.id }
        return copy(rules = if (remove) remaining else listOf(rule) + remaining)
    }
    return when (origin) {
        ScheduleOrigin.SCHOOL -> error("教务规则单独保存")
        ScheduleOrigin.MANUAL -> copy(manual = checkNotNull(manual).applyEdit())
        ScheduleOrigin.ICS -> copy(ics = checkNotNull(ics).applyEdit())
    }
}
