package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.data.model.TermStart
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleWeekTest {
    @Test fun tabEntryBuildsTheVisiblePageBeforeEitherNeighbour() {
        fun pages(ready: Int) = (0..17).filter { page -> shouldBuildWeek(page, 7, ready) { page == 7 } }
        assertEquals(listOf(7), pages(0))
        assertEquals(listOf(7, 8), pages(1))
        assertEquals(listOf(6, 7, 8), pages(2))
    }

    @Test fun earlyDragAndCalendarSelectionBypassWarmupWithoutExpandingTheWindow() {
        assertTrue(shouldBuildWeek(6, 7, 0) { true })
        assertTrue(shouldBuildWeek(8, 7, 0) { true })
        assertTrue(shouldBuildWeek(17, 17, 0) { true })
        assertTrue(shouldBuildWeek(6, 7, 2) { error("warm pages must not subscribe to dragging") })
        assertFalse(shouldBuildWeek(5, 7, 2) { true })
        assertFalse(shouldBuildWeek(9, 7, 2) { true })
    }

    @Test fun ordinaryDragAndFlingKeepTheOriginalWindowUntilIdle() {
        assertEquals(7, weekWindowCenter(7, 7, 0.45f))
        assertEquals(7, weekWindowCenter(7, 8, -0.30f))
        assertEquals(7, weekWindowCenter(7, 8, 0f))
        assertEquals(8, weekWindowCenter(8, 8, 0f))
        assertEquals(8, weekWindowCenter(8, 7, 0.25f))
        assertEquals(8, weekWindowCenter(8, 8, -0.1f))
    }

    @Test fun windowCoversBothVisiblePagesDuringFastReversalsAndLongJumps() {
        val pages = 0 until Semester.Legacy.teachingWeeks
        for (idle in pages) for (page in pages) {
            for (offset in listOf(-0.5f, -0.01f, 0f, 0.01f, 0.5f)) {
                val center = weekWindowCenter(idle, page, offset)
                val window = (center - 1)..(center + 1)
                assertTrue(page in window)
                if (offset < 0f && page > pages.first) assertTrue(page - 1 in window)
                if (offset > 0f && page < pages.last) assertTrue(page + 1 in window)
            }
        }
    }

    @Test fun emptyWeekRetainsAllColumnsAndSlots() {
        val days = ScheduleIndex.Empty.weekDays(1)
        assertEquals(Semester.Legacy.datesOf(1), days.map { it.date })
        for (day in days) {
            assertEquals((1..5).toList(), day.cells.map { it.slot })
            assertTrue(day.cells.all { it.span == 1 && it.entry == null })
        }
    }

    @Test fun sixPeriodsRetainAllWeekdaysAndTheLastPeriodEvenOnAWeekend() {
        val school = SchoolCalendar(
            "示例学校", "北校区", ZoneId.of("Asia/Tokyo"),
            SchoolCalendar.Legacy.slots + ("19:10" to "19:55"),
            listOf(TermStart(9), TermStart(1), TermStart(5, weeks = 8)), weekends = setOf(5, 6),
        )
        val semester = school.suggested(AcademicTerm(2026, 3))
        val friday = semester.firstMonday.plusDays(4)
        val days = ScheduleIndex.Builder(semester, school).apply {
            add(semester.firstMonday.toString(), 1, "连堂", "", "17:30", "19:55")
            add(friday.toString(), 1, "选修", "", "19:10", "19:55")
        }.build().weekDays(1)
        assertEquals(semester.datesOf(1), days.map { it.date })
        assertTrue(days.all { day -> day.cells.sumOf { it.span } == 6 })
        assertEquals(2, days.first().cells.last().span)
        assertEquals(6, days[4].cells.last().entry?.slot)
        assertNull(days.last().cells.last().entry)
    }

    @Test fun spanningCoursesKeepAllConflictingCoursesAccessible() {
        val date = Semester.Legacy.firstMonday.toString()
        val index = ScheduleIndex.Builder().apply {
            add(date, 1, "第三节", "", "12:30", "14:00")
            add(date, 1, "连堂", "A", "08:10", "11:30")
            add(date, 1, "重复", "", "08:10", "09:40")
            add(date, 1, "冲突", "", "10:00", "11:30")
            add(date, 2, "其他周", "", "14:20", "15:50")
        }.build()
        val cells = index.weekDays(1).first().cells
        assertEquals(listOf(1, 3, 4, 5), cells.map { it.slot })
        assertEquals(2, cells.first().span)
        assertEquals("连堂", cells.first().entry?.name)
        assertEquals(listOf("连堂", "重复", "冲突"), cells.first().entries.map { it.name })
        assertEquals("第三节", cells[1].entry?.name)
        assertNull(cells[2].entry)
        // The overview still receives all same-day entries, ordered by slot.
        assertEquals(listOf(1, 1, 2, 3, 4), index.entriesOn(date).map { it.slot })
    }

    @Test fun recurringLessonsKeepTheirOwnDatesWhenRevisitingWeeks() {
        val builder = ScheduleIndex.Builder()
        fun sunday(week: Int) = Semester.Legacy.datesOf(week).last().toString()
        for (week in 1..20) {
            builder.add(sunday(week), week, "课程", "A", "17:30", "19:05")
        }
        val index = builder.build()
        assertEquals(20, index.totalWeeks)
        assertEquals(20, index.size)
        for (week in listOf(1, 2, 20, 19, 16, 1)) {
            val entry = requireNotNull(index.weekDays(week).last().cells.last().entry)
            assertEquals(sunday(week), entry.date)
            assertEquals(week, entry.weekIndex)
            assertEquals("A", entry.place)
        }
    }

    @Test fun refreshReplacesTheRequestedDaysWithoutMutatingTheCachedSnapshot() {
        val builder = ScheduleIndex.Builder()
        val before = builder.build()
        builder.add(Semester.Legacy.firstMonday.toString(), 1, "新增", "", "08:10", "09:40")
        val after = builder.build()
        assertNull(before.weekDays(1).first().cells.first().entry)
        assertEquals("新增", after.weekDays(1).first().cells.first().entry?.name)
        assertEquals(Semester.Legacy.teachingWeeks, after.totalWeeks)
    }
}
