package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.data.local.ScheduleRuleEdit
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin

internal data class ScheduleInventory(
    val revision: Long,
    val data: LocalSchedules,
    val school: ScheduleIndex?,
    val providers: ScheduleProviders = ScheduleProviders.Default,
    val change: ScheduleRevisions.Change? = null,
)

internal sealed class ScheduleSourceProblem(message: String) : IllegalArgumentException(message)

internal class UnreadableCalendar(val revision: Long) :
    ScheduleSourceProblem("本学期的本地课表损坏，请在「课表来源」中重置或从备份恢复")

internal class LocalSnapshot(
    val revision: Long,
    val data: LocalSchedules,
    private val calendar: SchoolCalendar = SchoolCalendar.Legacy,
    private val providers: ScheduleProviders = ScheduleProviders.Default,
) {
    val result by lazy {
        val table = providers.selected(data) ?: return@lazy null
        ScheduleLoadResult(
            table.index(calendar), revision, fromCache = true, origin = data.active,
            localRules = table.rules, sourceRevision = revision,
        )
    }
}

internal fun LocalSchedules.withRule(
    origin: ScheduleOrigin, edit: ScheduleRuleEdit, providers: ScheduleProviders = ScheduleProviders.Default,
): LocalSchedules {
    require(active == origin)
    fun LocalTimetable.applyEdit(): LocalTimetable {
        edit.checkCalendar(semester.firstMonday)
        val rule = edit.resolve(rules.find { it.id == edit.id })
        val remaining = rules.filterNot { it.id == edit.id }
        return copy(rules = if (rule == null) remaining else listOf(rule) + remaining)
    }
    val local = providers.requireProvider(origin) as? ScheduleProvider.Local ?: error("教务规则单独保存")
    return local.write(this, checkNotNull(local.read(this)).applyEdit())
}
