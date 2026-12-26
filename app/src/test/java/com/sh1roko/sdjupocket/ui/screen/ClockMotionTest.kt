package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.data.local.OverviewOption
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

class ClockMotionTest {
    private fun changes(before: String, after: String): List<Pair<String, String>> {
        val a = clockCells(before)
        val b = clockCells(after)
        assertEquals(a.size, b.size)
        return a.zip(b).filter { it.first != it.second }
    }

    @Test fun carriesOnlyChangeAffectedCells() {
        assertEquals(listOf("4" to "5"), changes("12:34:54", "12:34:55"))
        assertEquals(listOf("0" to "1", "9" to "0"), changes("12:34:09", "12:34:10"))
        assertEquals(listOf("4" to "5", "5" to "0", "9" to "0"), changes("12:34:59", "12:35:00"))
        assertEquals(listOf("9" to "1", "" to "0", "5" to "0", "9" to "0"),
            changes("上午 9:59", "上午 10:00"))
        assertEquals(listOf("四" to "五"), changes("下午 四点零四", "下午 四点零五"))
        assertEquals(listOf("" to "二", "九" to ""), changes("上午 十一点十九", "上午 十一点二十"))
    }

    @Test fun cellsReconstructEveryMinuteWithoutMovingSeparators() {
        val digital = OverviewOptions().set(OverviewOption.Seconds, true)
        for (options in listOf(digital, digital.set(OverviewOption.Hour24, false),
            digital.set(OverviewOption.ChineseClock, true))) {
            var previous = clockCells(clockTime(LocalTime.MIDNIGHT, options))
            repeat(1440) {
                val label = clockTime(LocalTime.MIDNIGHT.plusMinutes(it.toLong()), options)
                val cells = clockCells(label)
                assertEquals(label, cells.joinToString(""))
                assertEquals(previous.size, cells.size)
                cells.forEachIndexed { index, glyph ->
                    if (glyph == ":" || glyph == "点") assertEquals(glyph, previous[index])
                }
                previous = cells
            }
        }
    }

    @Test fun allTicksAdvanceClockwiseIncludingNoonAndMidnight() {
        for (seconds in listOf(false, true)) {
            val step = if (seconds) 1 else 60
            for (tick in 0 until 86400 step step) {
                val time = LocalTime.ofSecondOfDay(tick.toLong())
                val target = dialTime(time, seconds)
                val previous = dialTime(time.minusSeconds(step.toLong()), seconds)
                assertEquals(step, target - dialTickStart(previous, target, seconds))
            }
        }
    }

    @Test fun jumpsSnapAndMinuteClockIgnoresSeconds() {
        assertEquals(60, dialTime(LocalTime.of(12, 1, 59), false))
        assertEquals(3600, dialTickStart(5, 3600, true))
        assertEquals(38, dialTickStart(39, 38, true))
        assertEquals(180, dialTickStart(60, 180, false))
    }
}
