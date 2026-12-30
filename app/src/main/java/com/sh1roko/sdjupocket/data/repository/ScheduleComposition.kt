package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.*
import com.sh1roko.sdjupocket.platform.api.ProviderPlan
import com.sh1roko.sdjupocket.platform.api.overlapFlags
import java.time.LocalDate

private class CalendarSpanProblem : ScheduleSourceProblem("合并后超过 60 周，请调整本学期的来源或起始日期")

/** Only the calendar is shared. Neither the raw lesson indexes nor their rules are rewritten. */
internal class CombinedTimetable(
    order: List<ScheduleOrigin>,
    override val sources: List<ScheduleLoadResult>,
) : ScheduleComposition {
    private val plan = ProviderPlan(order)
    override val order = plan.order
    private val first = sources.minOf { it.schedule.semester.firstMonday }
    private val semester = Semester(first, span(sources.map {
        it.schedule.semester.mondayOf(it.schedule.totalWeeks)
    }))

    private fun span(endDates: List<LocalDate>): Int {
        val weeks = java.time.temporal.ChronoUnit.WEEKS.between(first, endDates.max()) + 1
        if (weeks !in 1L..60L) throw CalendarSpanProblem()
        return weeks.toInt()
    }

    fun result(calendar: SchoolCalendar, revision: Long, school: ScheduleLoadResult?) = ScheduleLoadResult(
        ScheduleIndex.Builder(semester, calendar).build(),
        updatedAt = school?.updatedAt ?: revision,
        fromCache = school?.fromCache ?: true,
        error = if (sources.size < order.size) "教务课表暂无缓存，仅显示本地课程" else school?.error,
        origin = order.first(), sourceRevision = revision, composition = this,
    )

    override fun project(rows: List<ScheduleRule>?): MergedSchedule = object : MergedSchedule {
        override val layers = sources.filterNot { rows == null && it.includesSchool }.map { ScheduleProjection(it, rows) }
        private val byOrigin = layers.associateBy { it.origin }
        override val lastWeek = span(layers.map { it.calendar.mondayOf(it.calendar.teachingWeeks) })

        override fun mergedOn(date: LocalDate): List<MergedLesson> {
            val week = semester.weekOf(date)
            if (week !in 1..lastWeek) return emptyList()
            val matches = plan.merge({ id ->
                byOrigin[id]?.takeIf { it.covers(date) }?.entriesOn(date).orEmpty()
            }) { entry ->
                LessonKey(entry.name.trim(), entry.place.trim(), entry.startTime, entry.endTime)
            }
            val conflicts = matches.overlapFlags({ it.preferred.value.startTime }, { it.preferred.value.endTime })
            return matches.mapIndexed { i, match ->
                MergedLesson(match.preferred.value.copy(weekIndex = week), match.originals, conflicts[i])
            }.sortedWith(compareBy({ it.entry.slot }, { it.entry.startTime }))
        }
    }

    private data class LessonKey(val name: String, val place: String, val start: String, val end: String)
}
