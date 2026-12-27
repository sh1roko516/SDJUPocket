package com.sh1roko.sdjupocket.widget

import com.sh1roko.sdjupocket.data.local.WidgetAppearance
import com.sh1roko.sdjupocket.data.local.WidgetOption
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.RuleKind
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleRules
import com.sh1roko.sdjupocket.data.model.Semester
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetDataTest {
    @Test fun everyWidgetHasIndependentReversibleSettings() {
        val groups = WidgetKind.entries.map { it.options }
        assertTrue(groups.all { it.size >= 3 })
        assertEquals(WidgetOption.entries.size, groups.flatten().size)
        assertEquals(WidgetOption.entries.toSet(), groups.flatten().toSet())
        val defaults = WidgetAppearance(monet = true, showIcons = false)
        for (group in groups) {
            val changed = group.fold(defaults) { style, option -> style.set(option, !option.default) }
            val decoded = defaults.copy(changes = WidgetOption.decode(changed.encode()))
            assertEquals(changed, decoded)
            assertEquals(defaults, group.fold(decoded) { style, option -> style.set(option, option.default) })
        }
        for (bad in listOf("unknown", "nextSlot,nextSlot", "nextSlot,")) {
            assertTrue(runCatching { WidgetOption.decode(bad) }.isFailure)
        }
    }

    @Test fun hiddenPastLessonsDoNotBackfillOrPullTomorrowIntoToday() {
        val current = agenda("08:10")
        assertEquals(listOf("课程0"), current.visibleToday(1, true).map { it.name })
        assertEquals("课程1", agenda("09:40").visibleToday(1, true).single().name)
        val end = agenda("19:05")
        assertTrue(end.visibleToday(5, true).isEmpty())
        assertNull(end.nextLesson(false))
        assertEquals("次日课程", end.nextLesson(true)?.name)
    }

    private val monday = Semester.Legacy.firstMonday
    private val index = ScheduleIndex.Builder().apply {
        ScheduleEntry.TIME_SLOTS.forEachIndexed { i, (start, end) ->
            add(monday.toString(), 1, "课程$i", "教室", start, end)
        }
        add(monday.plusDays(1).toString(), 1, "次日课程", "", "10:00", "11:30")
        add(monday.plusWeeks(1).toString(), 2, "下周课程", "", "08:10", "09:40")
    }.build()

    private fun agenda(time: String, day: Long = 0, vararg rules: ScheduleRule) =
        WidgetAgenda.from(index, ScheduleRules(rules.toList()), monday.plusDays(day).atTime(LocalTime.parse(time)))

    @Test fun classStartsAndEndsAtTheActualMinute() {
        val before = agenda("08:09")
        assertEquals(monday.atTime(8, 10), before.nextChange())
        assertFalse(before.ongoing(before.next!!))
        val start = agenda("08:10")
        assertTrue(start.ongoing(start.next!!))
        assertEquals(monday.atTime(9, 40), start.nextChange())
        val end = agenda("09:40")
        assertEquals("课程1", end.next?.name)
        assertEquals(monday.atTime(10, 0), end.nextChange())
    }

    @Test fun rowBudgetReservesTheCornersAndAdaptsToLargeText() {
        assertEquals(2, dayRowCount(110, 1f))
        assertEquals(3, dayRowCount(144, 1f))
        assertEquals(2, dayRowCount(144, 1.4f))
        assertEquals(1, dayRowCount(110, 2f))
        assertEquals(5, dayRowCount(380, 1f))
    }

    @Test fun smallDayWidgetKeepsCurrentOrNextClassInView() {
        assertEquals(listOf("课程2", "课程3"), agenda("12:45").visibleToday(2).map { it.name })
        val late = agenda("19:05")
        assertEquals(listOf("课程3", "课程4"), late.visibleToday(2).map { it.name })
        assertEquals("次日课程", late.next?.name)
        assertEquals(monday.plusDays(1).atStartOfDay(), late.nextChange())
        assertNull(agenda("13:00", 1).next)
    }

    @Test fun sundayLooksIntoNextWeekWithoutChangingDisplayedWeek() {
        val sunday = agenda("23:59", 6)
        assertEquals(1, sunday.week)
        assertEquals("下周课程", sunday.next?.name)
        assertEquals(7, sunday.days.size)
        assertEquals(2, agenda("00:00", 7).week)
        assertNull(agenda("09:00", -7).week)
    }

    @Test fun localRulesApplyToAllSizesAndPreserveOverlaps() {
        val current = agenda("07:00", 0,
            ScheduleRule(RuleKind.Hide, target = "课程0"),
            ScheduleRule(RuleKind.Edit, target = "课程1", place = "新教室"),
            ScheduleRule(RuleKind.Add, weekday = 1, slot = 1, span = 2, weeks = setOf(1), name = "实验"),
        )
        assertEquals("实验", current.next?.name)
        assertEquals("实验", current.cell(0, 1).single().name)
        assertEquals(setOf("实验", "课程1"), current.cell(0, 2).map { it.name }.toSet())
        assertEquals("新教室", current.today.single { it.name == "课程1" }.place)
        assertEquals("课程0", agenda("07:00").next?.name)
    }

    @Test fun electricityKeepsZeroButNeverReusesOldOrOtherRoomsUsage() {
        val reading = ElecReading("A", monday.toString(), 0.0, 0.0)
        val others = listOf(reading.copy(roomId = "B", yesterdayUsage = 7.0))
        assertEquals(WidgetPower(0.0, monday.toString(), 0.0), WidgetPower.from(reading, others + reading, monday))
        assertNull(WidgetPower.from(reading, others, monday)?.yesterday)
        assertNull(WidgetPower.from(reading, listOf(reading), monday.plusDays(1))?.yesterday)
        assertNull(WidgetPower.from(reading.copy(balance = null), others, monday))
        assertEquals(9.8, WidgetPower.from(reading, listOf(reading.copy(yesterdayUsage = 9.8)), monday)?.yesterday)
    }
}
