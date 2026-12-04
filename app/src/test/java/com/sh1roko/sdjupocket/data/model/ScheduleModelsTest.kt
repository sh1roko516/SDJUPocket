package com.sh1roko.sdjupocket.data.model

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class ScheduleModelsTest {

    private val monday = LocalDate.of(2026, 11, 30)

    private fun entry(date: LocalDate) = ScheduleEntry(
        date = date.toString(),
        name = "课程",
        place = "",
        startTime = "08:10",
        endTime = "09:40",
        weekIndex = 12,
        slot = 1,
    )

    @Test
    fun weekendColumnsHideWhenTheWeekHasNoWeekendClasses() {
        val entries = listOf(entry(monday), entry(monday.plusDays(2)), entry(monday.plusDays(4)))

        assertEquals(listOf(0, 1, 2, 3, 4), ScheduleEntry.visibleWeekDays(entries, monday))
    }

    @Test
    fun emptyWeekStillKeepsMondayToFriday() {
        assertEquals(listOf(0, 1, 2, 3, 4), ScheduleEntry.visibleWeekDays(emptyList(), monday))
    }

    @Test
    fun saturdayClassShowsOnlyTheSaturdayColumn() {
        val entries = listOf(entry(monday), entry(monday.plusDays(5)))

        assertEquals(listOf(0, 1, 2, 3, 4, 5), ScheduleEntry.visibleWeekDays(entries, monday))
    }

    @Test
    fun bothWeekendColumnsShowWhenBothDaysHaveClasses() {
        val entries = listOf(entry(monday.plusDays(6)), entry(monday.plusDays(5)))

        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6), ScheduleEntry.visibleWeekDays(entries, monday))
    }

    @Test
    fun classesFromOtherWeeksDoNotAffectTheResult() {
        val entries = listOf(entry(monday.minusWeeks(1).plusDays(5)), entry(monday.plusWeeks(1).plusDays(6)))

        assertEquals(listOf(0, 1, 2, 3, 4), ScheduleEntry.visibleWeekDays(entries, monday))
    }
}
