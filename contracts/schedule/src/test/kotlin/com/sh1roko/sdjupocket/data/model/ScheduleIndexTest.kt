package com.sh1roko.sdjupocket.data.model

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleIndexTest {
    @Test fun legacyCalendarAndSlotFallbackRemainCompatible() {
        val legacy = Semester.Legacy
        assertEquals(Semester(LocalDate.of(2026, 9, 14), 18), legacy)
        assertEquals(0, legacy.weekOf(LocalDate.of(2026, 9, 13)))
        assertEquals(18, legacy.weekOf(LocalDate.of(2027, 1, 17)))
        assertEquals(listOf("08:10-09:40", "10:00-11:30", "12:30-14:00", "14:20-15:50", "17:30-19:05"),
            ScheduleEntry.TIME_SLOTS.map { (start, end) -> "$start-$end" })
        assertEquals(1, ScheduleEntry.slotOf("09:05"))
        assertEquals(2, ScheduleEntry.slotOf(" 10:00:00 "))
        assertEquals(3, ScheduleEntry.spanOf("12:30", "19:05:00"))
    }

    @Test fun sundayMakeupAndNextMondayKeepTheirDatesAfterRefreshing() {
        val sunday = LocalDate.of(2027, 1, 3)
        val monday = sunday.plusDays(1)
        val builder = ScheduleIndex.Builder().apply {
            add(sunday.toString(), 16, "晚课", "", "17:30", "19:05")
            add(sunday.toString(), 16, "补课", "A", "08:10", "11:30")
        }
        val before = builder.build()
        builder.add(monday.toString(), 17, "补课", "A", "08:10", "11:30")
        val after = builder.build()
        assertTrue(before.entriesOn(monday.toString()).isEmpty())
        assertEquals(listOf(1, 5), after.entriesOn(sunday.toString()).map { it.slot })
        val first = after.entriesOn(sunday.toString()).first()
        val hide = ScheduleRule.forCourse(first, RuleKind.Hide, whole = false)
        assertEquals("2026-09-14/Hide/7/1/16/补课", hide.id)
        val rules = ScheduleRules(listOf(hide))
        assertEquals("晚课", rules.entriesOn(after, sunday).single().name)
        assertEquals(17, rules.entriesOn(after, monday).single().weekIndex)
        assertEquals(2, after.entriesOn(sunday.toString()).first().span)
    }
}
