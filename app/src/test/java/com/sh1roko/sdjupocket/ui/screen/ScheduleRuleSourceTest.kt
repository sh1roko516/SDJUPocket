package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.data.model.*
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleUiState
import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduleRuleSourceTest {
    @Test fun conflictsFollowDatesAndReportTheEditedSourcesWeek() {
        val manual = Semester.Legacy
        val imported = Semester(manual.firstMonday.plusWeeks(1), 2)
        val index = ScheduleIndex.Builder(imported).apply {
            add(imported.mondayOf(1).toString(), 1, "重叠", "", "09:00", "10:00")
            add(imported.mondayOf(2).toString(), 2, "首尾相接", "", "09:40", "10:00")
        }.build()
        val layer = ScheduleProjection(
            ScheduleLoadResult(index, 1L, true, origin = ScheduleOrigin.ICS), emptyList(),
        )
        val editor = ScheduleUiState(schedule = ScheduleIndex.Builder(manual).build(), origin = ScheduleOrigin.MANUAL)
        assertEquals(setOf(2), editor.occupiedWeeks(listOf(layer), "draft", setOf(1, 2, 3), 1, 1, 1))
    }

    @Test fun onlyTheEditedSourcesOwnCopyIsExcluded() {
        val course = ScheduleRule(RuleKind.Add, name = "同名", weekday = 1, slot = 1, weeks = setOf(1))
        val editor = ScheduleUiState(origin = ScheduleOrigin.MANUAL, rules = ScheduleRules(listOf(course)))
        val other = ScheduleProjection(
            ScheduleLoadResult(editor.schedule, 1L, true, origin = ScheduleOrigin.ICS, localRules = listOf(course)),
            emptyList(),
        )
        fun conflicts(layers: List<ScheduleProjection>) =
            editor.occupiedWeeks(layers, course.customId, course.weeks, course.weekday, course.slot, course.slot)
        assertEquals(emptySet<Int>(), conflicts(emptyList()))
        assertEquals(setOf(1), conflicts(listOf(other)))
    }
}
