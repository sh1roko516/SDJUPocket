package com.sh1roko.sdjupocket.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleRulesTest {
    private val monday = Semester.Legacy.firstMonday
    private fun schedule(room: String = "A") = ScheduleIndex.Builder().apply {
        for (week in 1..2) {
            val date = Semester.Legacy.mondayOf(week).toString()
            add(date, week, "机械设计", room, "08:10", "11:30")
            add(date, week, "机械设计", "B", "12:30", "14:00")
        }
    }.build()

    private val original = schedule()
    private val first = original.entriesOn(monday.toString()).first()
    private val all = ScheduleRule.forCourse(first, RuleKind.Edit, true).copy(name = "设计", teacher = "老师")
    private val once = ScheduleRule.forCourse(first, RuleKind.Edit, false).copy(place = "实验室")
    private val custom = ScheduleRule(RuleKind.Add, name = "机械设计", weekday = 1, slot = 4, span = 2, weeks = setOf(1, 3))

    @Test fun dayLookupPreservesEditOrderAndSnapshotsSelectedWeeks() {
        val selected = mutableSetOf(1, 3)
        val extra = custom.copy(name = "实训", weeks = selected)
        val rules = ScheduleRules(listOf(once, once.copy(place = "旧教室"), all, custom, extra))
        selected.clear()
        val entries = rules.entriesOn(original, monday)
        assertEquals(listOf("设计", "设计", "机械设计", "实训"), entries.map { it.name })
        assertEquals("实验室", entries.first().place)
        assertEquals(4, rules.lessonCount(original, monday))
        assertEquals(2, rules.lessonCount(original, monday.plusWeeks(2)))
        assertEquals(setOf(1, 3), rules.items.last().weeks)
    }

    @Test fun countsMatchTheGridForSingleAndWholeCourseHidesInEitherOrder() {
        val hideOnce = once.copy(kind = RuleKind.Hide)
        val hideAll = all.copy(kind = RuleKind.Hide)
        for (hide in listOf(hideOnce, hideAll)) {
            val rows = listOf(once, all, hide, custom)
            for (source in listOf(rows, rows.reversed())) {
                val rules = ScheduleRules(source)
                assertEquals(if (hide.wholeCourse) 1 else 2, rules.lessonCount(original, monday))
                for (week in 1..4) for (date in Semester.Legacy.datesOf(week)) {
                    assertEquals(rules.entriesOn(original, date).count { it.weekIndex == week }, rules.lessonCount(original, date))
                }
            }
        }
    }

    @Test fun editsLayerByFieldAndLeaveTheRawCacheUntouched() {
        val rules = ScheduleRules(listOf(all, once))
        val edited = rules.entriesOn(original, monday).first()
        assertEquals(2, once.span)
        assertEquals("实验室", edited.place)
        assertEquals("设计", edited.name)
        assertEquals("老师", edited.teacher)
        assertEquals("机械设计", edited.originalName)
        assertEquals("B", rules.entriesOn(original, monday).last().place)
        assertEquals("C", rules.entriesOn(schedule("C"), monday.plusWeeks(1)).first().place)
        assertEquals("A", original.entriesOn(monday.toString()).first().place)
        assertEquals("机械设计", original.entriesOn(monday.toString()).first().name)
    }

    @Test fun hideTargetsOriginalNameAndNeverHidesACustomCourse() {
        val renamed = ScheduleRules(listOf(all)).entriesOn(original, monday).first()
        val hide = ScheduleRule.forCourse(renamed, RuleKind.Hide, false)
        val rules = ScheduleRules(listOf(once, all, hide))
        assertEquals(3, rules.entriesOn(original, monday).single().slot)
        assertEquals(2, rules.entriesOn(original, monday.plusWeeks(1)).size)
        val whole = ScheduleRule.forCourse(renamed, RuleKind.Hide, true)
        val hidden = ScheduleRules(listOf(all, whole, custom))
        assertEquals(custom.customId, hidden.entriesOn(original, monday).single().customId)
        assertTrue(hidden.entriesOn(original, monday.plusWeeks(1)).isEmpty())
    }

    @Test fun additionsOnlyAppearOnChosenDaysEvenWithoutCachedCourses() {
        val rules = ScheduleRules(listOf(custom))
        fun at(days: Long) = rules.entriesOn(ScheduleIndex.Empty, monday.plusDays(days))
        assertEquals("14:20", at(0).single().startTime)
        assertEquals("19:05", at(0).single().endTime)
        assertTrue(at(1).isEmpty())
        assertTrue(at(7).isEmpty())
        assertEquals(3, at(14).single().weekIndex)
        assertEquals(custom.id, custom.copy(name = "改名", weeks = setOf(2)).id)
    }

    @Test fun disabledAndOtherSemesterRulesHaveNoEffect() {
        val past = monday.minusWeeks(26).toString()
        val rules = ScheduleRules(listOf(all.copy(enabled = false), once.copy(term = past), custom.copy(term = past)))
        assertEquals(listOf(all.copy(enabled = false)), rules.items)
        assertEquals(original.entriesOn(monday.toString()), rules.entriesOn(original, monday))
    }

    @Test fun rejectBrokenOrOutOfRangeRules() {
        for (bad in listOf(custom.copy(slot = 5), custom.copy(weekday = 0), custom.copy(weeks = emptySet()),
            custom.copy(weeks = setOf(61)), custom.copy(name = " "), once.copy(weeks = setOf(1, 2)))) {
            assertThrows(IllegalArgumentException::class.java) { bad.validate() }
        }
    }
}
