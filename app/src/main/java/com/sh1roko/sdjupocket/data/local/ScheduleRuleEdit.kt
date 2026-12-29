package com.sh1roko.sdjupocket.data.local

import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.data.model.ScheduleRule

internal class RuleConflict(message: String = "这条规则已变更，请返回后重新打开") : IllegalStateException(message)

/** Null is an assertion that the ID did not exist when this editor or confirmation opened. */
internal class ScheduleRuleEdit(
    private val original: ScheduleRule?,
    private val draft: ScheduleRule,
    private val remove: Boolean = false,
) {
    val id = draft.id

    init {
        require(original == null || original.id == id)
        require(!remove || original != null)
    }

    fun validate(calendar: SchoolCalendar) {
        if (!remove) draft.validate(calendar)
    }

    fun checkCalendar(firstMonday: java.time.LocalDate?) {
        if (firstMonday == null || firstMonday.toString() != draft.term) {
            throw RuleConflict("教学日历已更改，请重新打开课表")
        }
    }

    /** Compare the full value. Restores may contain two different edits with the same timestamp. */
    fun resolve(current: ScheduleRule?): ScheduleRule? {
        if (original != current) throw RuleConflict()
        if (remove) return null
        return draft.copy(updatedAt = SchoolTimestamps.next(current?.updatedAt ?: draft.updatedAt))
    }
}
