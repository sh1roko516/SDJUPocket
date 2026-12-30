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
    // Resolve only on read. The inventory must still open when a saved registration disappears.
    private val selected by lazy { providers.resolve(data) }
    val includesSchool get() = ScheduleProvider.School in selected
    private val locals by lazy {
        selected.filterIsInstance<ScheduleProvider.Local>().map { provider ->
            val table = checkNotNull(provider.read(data))
            ScheduleLoadResult(
                table.index(calendar), revision, fromCache = true, origin = provider.origin,
                localRules = table.rules, sourceRevision = revision,
            )
        }
    }

    val result by lazy { compose(null) }

    fun compose(school: ScheduleLoadResult?): ScheduleLoadResult? {
        if (data.overlays.isEmpty()) {
            return if (includesSchool) school?.copy(sourceRevision = revision) else locals.single()
        }
        val remote = school.takeIf { includesSchool }
        val layers = (locals + listOfNotNull(remote)).sortedBy { data.order.indexOf(it.origin) }
        return CombinedTimetable(data.order, layers).result(calendar, revision, remote)
    }
}

internal fun LocalSchedules.withRule(
    origin: ScheduleOrigin, edit: ScheduleRuleEdit, providers: ScheduleProviders = ScheduleProviders.Default,
): LocalSchedules {
    require(origin in order)
    fun LocalTimetable.applyEdit(): LocalTimetable {
        edit.checkCalendar(semester.firstMonday)
        val rule = edit.resolve(rules.find { it.id == edit.id })
        val remaining = rules.filterNot { it.id == edit.id }
        return copy(rules = if (rule == null) remaining else listOf(rule) + remaining)
    }
    val local = providers.requireProvider(origin) as? ScheduleProvider.Local ?: error("教务规则单独保存")
    return local.write(this, checkNotNull(local.read(this)).applyEdit())
}
