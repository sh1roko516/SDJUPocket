package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.contracts.academic.Exam
import com.sh1roko.sdjupocket.contracts.academic.ExamGroup
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewLayout
import com.sh1roko.sdjupocket.data.local.OverviewOption
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class OverviewLayoutTest {
    @Test fun everyCardHasItsOwnOptionsAndMissingCreditsAreNotZero() {
        for (item in OverviewItem.entries) assertEquals(true, OverviewOption.entries.count { it.card == item } >= 2)
        assertEquals("2.15", creditGap("160", "157.85"))
        assertEquals("0", creditGap("160", "163"))
        for (bad in listOf("", "未知", "NaN", "-1", "1E1000000")) assertEquals(null, creditGap("160", bad))
        assertEquals(null, creditGap("0", "0"))
    }


    @Test fun hiddenCardsKeepTheirPositionAndCanAllBeHidden() {
        val moved = OverviewLayout().move(OverviewItem.Plan, 0).show(OverviewItem.Plan, false)
        val restored = OverviewLayout.decode(moved.encode())
        assertEquals(moved, restored)
        assertEquals(OverviewItem.Plan, restored.show(OverviewItem.Plan, true).visible.first())
        val empty = moved.copy(hidden = OverviewItem.entries.toSet())
        assertEquals(empty, OverviewLayout.decode(empty.encode()))
        assertEquals(0, empty.visible.size)
    }

    @Test fun legacyLayoutsHaveTheSameDefaultsAndEncoding() {
        val original = "clock,schedule,homework,exams,electricity,card,station,plan"
        val layout = OverviewLayout.decode(original)
        assertEquals(OverviewLayout(), layout)
        assertEquals(original, layout.encode())
        assertEquals("08:09", clockTime(LocalTime.of(8, 9, 7), layout.options))
        assertThrows(IllegalArgumentException::class.java) { OverviewLayout.decode("clock|seconds,seconds") }
        assertThrows(NoSuchElementException::class.java) { OverviewLayout.decode("clock|unknown") }
    }

    @Test fun allCardOptionsSurviveHidingReorderingAndResetIndependently() {
        val changed = OverviewOption.entries.fold(OverviewOptions()) { options, field ->
            options.set(field, !field.default)
        }
        val layout = OverviewLayout(options = changed).show(OverviewItem.Clock, false).move(OverviewItem.Card, 0)
        val restored = OverviewLayout.decode(layout.encode()).show(OverviewItem.Clock, true)
        assertEquals(changed, restored.options)
        assertEquals(OverviewItem.Card, restored.visible.first())
        val reset = restored.options.reset(OverviewItem.Clock)
        OverviewOption.entries.forEach { field ->
            assertEquals(if (field.card == OverviewItem.Clock) field.default else !field.default, reset[field])
        }
        assertEquals(OverviewOptions(), OverviewItem.entries.fold(changed) { opt, item -> opt.reset(item) })
    }

    @Test fun clockHandlesMidnightNoonAndSeconds() {
        val twelve = OverviewOptions().set(OverviewOption.Hour24, false)
        assertEquals("凌晨 12:00", clockTime(LocalTime.MIDNIGHT, twelve))
        assertEquals("中午 12:00", clockTime(LocalTime.NOON, twelve))
        val seconds = twelve.set(OverviewOption.Seconds, true)
        assertEquals("下午 1:05:07", clockTime(LocalTime.of(13, 5, 7), seconds))
        assertEquals("23:59:59", clockTime(LocalTime.MAX, seconds.set(OverviewOption.Hour24, true)))
    }

    @Test fun bothTwelveHourFormatsUseTheSameDayPeriods() {
        val digital = OverviewOptions().set(OverviewOption.Hour24, false)
        val chinese = digital.set(OverviewOption.ChineseClock, true)
        val periods = listOf(0 to "凌晨", 5 to "早上", 8 to "上午", 12 to "中午", 13 to "下午", 17 to "傍晚", 19 to "晚上")
        periods.forEachIndexed { index, (hour, period) ->
            val start = LocalTime.of(hour, 0)
            val end = LocalTime.of(periods.getOrNull(index + 1)?.first ?: 0, 0).minusSeconds(1)
            for (time in listOf(start, end)) {
                for (options in listOf(digital, chinese)) {
                    assertEquals(period, clockTime(time, options).substringBefore(' '))
                }
                assertEquals(time.toString().take(5), clockTime(time, digital.set(OverviewOption.Hour24, true)))
            }
        }
    }

    @Test fun chineseClockUsesSpokenHoursAndZeroPaddedMinutes() {
        val options = OverviewOptions().set(OverviewOption.ChineseClock, true)
        fun check(hour: Int, minute: Int, expected: String) {
            assertEquals(expected, clockTime(LocalTime.of(hour, minute, 58), options))
        }
        check(16, 4, "下午 四点零四")
        check(11, 28, "上午 十一点二十八")
        check(0, 0, "凌晨 十二点整")
        check(12, 0, "中午 十二点整")
        check(2, 2, "凌晨 两点零二")
        check(10, 10, "上午 十点十")
        check(13, 11, "下午 一点十一")
        check(14, 20, "下午 两点二十")
        check(23, 59, "晚上 十一点五十九")
    }

    @Test fun chineseClockMasksDigitalOptionsAndPreservesThemAcrossRestore() {
        for (hour24 in listOf(true, false)) for (seconds in listOf(true, false)) {
            val digital = OverviewOptions().set(OverviewOption.Hour24, hour24)
                .set(OverviewOption.Seconds, seconds).set(OverviewOption.ClockMotion, false)
            val layout = OverviewLayout(options = digital.set(OverviewOption.ChineseClock, true))
            val restored = OverviewLayout.decode(layout.encode()).options
            for (field in listOf(OverviewOption.Hour24, OverviewOption.Seconds)) {
                assertEquals(false, restored.isAvailable(field))
                assertEquals(false, restored[field])
            }
            assertEquals(false, restored[OverviewOption.ClockMotion])
            assertEquals(true, restored.isAvailable(OverviewOption.ClockMotion))
            assertEquals(digital, restored.set(OverviewOption.ChineseClock, false))
            assertEquals(OverviewOptions(), restored.reset(OverviewItem.Clock))
        }
        assertEquals(true, OverviewLayout.decode("clock").options[OverviewOption.ClockMotion])
    }

    @Test fun wideLayoutKeepsOrderIncludingReversedPair() {
        val items = listOf(OverviewItem.Station, OverviewItem.Card, OverviewItem.Electricity, OverviewItem.Schedule)
        assertEquals(items, overviewRows(items, true).flatten())
        assertEquals(3, overviewRows(items, true).size)
        assertEquals(4, overviewRows(items, false).size)
        assertEquals(3, overviewRows(listOf(OverviewItem.Card, OverviewItem.Plan, OverviewItem.Electricity), true).size)
    }

    @Test fun layoutValidatesIdsAndKeepsMissingItemsDisabled() {
        assertThrows(IllegalArgumentException::class.java) { OverviewLayout.decode("clock,-clock") }
        assertThrows(NoSuchElementException::class.java) { OverviewLayout.decode("bad") }
        assertEquals(listOf(OverviewItem.Clock), OverviewLayout.decode("clock").visible)
    }

    @Test fun nearestExamIgnoresFinishedAndStaleRowsAndPreservesUnknownTimes() {
        fun exam(time: String) = Exam(time, "", time, "", emptyMap())
        val rows = listOf(
            ExamGroup(true, listOf(exam("2027-01-03")), emptyList()),
            ExamGroup(false, listOf(exam("待定"), exam("2027年1月5日 8:30"), exam("2027-01-02 08:00~09:00"),
                exam("2027-01-02 08:45-10:00"), exam("2027-01-01")), emptyList()),
        )
        val result = upcomingExams(rows, LocalDateTime.parse("2027-01-02T09:00"))
        assertEquals(listOf("2027-01-02 08:45-10:00", "2027年1月5日 8:30", "待定"), result.map { it.time })
    }
}
