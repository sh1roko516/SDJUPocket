package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduleSummaryTest {
    private val lesson = ScheduleEntry("2026-09-14", "电路", "教学楼 B203", "08:10", "09:40", 1, 1)
    private val next = lesson.copy(name = "实验", startTime = "10:00", endTime = "11:30", slot = 2)
    private val entries = listOf(lesson, next)

    @Test fun offlineTimestampUsesTheCampusDateEvenWhenTheDeviceIsElsewhere() {
        val millis = Instant.parse("2027-05-02T15:15:00Z").toEpochMilli()
        assertEquals("05-02 23:15", formatScheduleTime(millis))
        assertEquals("05-03 00:15", formatScheduleTime(millis, ZoneId.of("Asia/Tokyo")))
    }

    @Test fun lessonBoundariesAndRemainingMinutesShareTheSameCampusClock() {
        fun at(time: String) = lessonStatus(entries, LocalTime.parse(time), false)
        assertEquals(LessonStatus("下一节 08:10 · 电路", "1 分钟后 · B203"), at("08:09:59"))
        assertEquals("1 分钟后 · B203", at("08:09:59.500").detail)
        assertEquals("1 分钟后 · B203", at("08:09").detail)
        assertEquals("2 分钟后 · B203", at("08:08:59.999999999").detail)
        assertEquals("上课中 · 电路", at("08:10").title)
        assertEquals("08:10-09:40 · 50% · B203", at("08:55").detail)
        assertEquals("下一节 10:00 · 实验", at("09:40").title)
        assertEquals("今天的课已结束", at("11:30").title)
        assertEquals("首节 08:10 · 电路", lessonStatus(entries, LocalTime.MAX, true).title)
    }

    @Test fun missingTimesDoNotCrashOrClaimThatAllLessonsHaveFinished() {
        val bad = listOf(lesson.copy(startTime = "?"), next.copy(endTime = ""))
        assertEquals("部分上课时间未标注", lessonStatus(bad, LocalTime.NOON, false).detail)
        assertEquals("今天没课", lessonStatus(emptyList(), LocalTime.NOON, false).title)
        assertEquals("明天没课", lessonStatus(emptyList(), LocalTime.NOON, true).title)
    }
}
