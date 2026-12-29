package com.sh1roko.sdjupocket.features.schedule

import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.data.model.Semester
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class IcsImportTest {
    private val monday = LocalDate.of(2026, 9, 14)
    private val semester = Semester(monday, 8)

    private fun event(
        extra: String = "",
        name: String = "物理",
        start: String = "DTSTART:20260914T081000",
        end: String = "DTEND:20260914T094000",
    ) = "BEGIN:VEVENT\nSUMMARY:$name\n$start\n$end\n$extra\nEND:VEVENT"

    private fun calendar(vararg events: String) =
        events.joinToString("\n", "BEGIN:VCALENDAR\nVERSION:2.0\n", "\nEND:VCALENDAR")

    private fun preview(vararg events: String) = IcsImport.parse(calendar(*events), semester)

    @Test fun unfoldsLinesBeforeUnescapingTextAndIgnoresAlarmAndTimezoneMetadata() {
        val raw = """
            BEGIN:VCALENDAR
            BEGIN:VTIMEZONE
            TZID:Asia/Shanghai
            BEGIN:STANDARD
            DTSTART:19700101T000000
            END:STANDARD
            END:VTIMEZONE
            BEGIN:VEVENT
            SUMMARY;LANGUAGE=zh-CN:高等数
             学\,A\;B\\C\n实验
            LOCATION;ALTREP="https://example.org/a;b":楼:
             103
            DTSTART;TZID="Asia/Shanghai":20260914T0745
            DTEND;TZID=Asia/Shanghai:20260914T091500
            BEGIN:VALARM
            SUMMARY:提醒
            END:VALARM
            END:VEVENT
            END:VCALENDAR
        """.trimIndent().replace("\n 103", "\n\t103").replace("\n", "\r\n")
        val expected = ImportedLesson(monday, "高等数学,A;B\\C 实验", "楼:103", LocalTime.of(7, 45), LocalTime.of(9, 15))
        assertEquals(IcsPreview(listOf(expected), 0, 0), IcsImport.parse("\uFEFF$raw", semester))
    }

    @Test fun usesSchoolZoneForFloatingEventsAndConvertsUtcBeforeWeeklyClipping() {
        val profile = SchoolCalendar(
            "海港学院", "海港", java.time.ZoneId.of("Asia/Tokyo"),
            SchoolCalendar.Legacy.slots, SchoolCalendar.Legacy.terms,
        )
        val text = calendar(
            event("RRULE:FREQ=WEEKLY;COUNT=2", start = "DTSTART:20260913T153000Z", end = "DURATION:PT15M"),
            event(start = "DTSTART:20260914T081000"),
        )
        val rows = IcsImport.parse(text, semester, profile).lessons
        assertEquals(listOf(monday, monday, monday.plusWeeks(1)), rows.map { it.date })
        assertEquals(listOf("00:30", "08:10", "00:30"), rows.map { it.start.toString() })
    }

    @Test fun clipsByShanghaiDateAfterConversionAndAcceptsDurationOrExplicitEnd() {
        fun utc(time: String) = event(start = "DTSTART:$time", end = "DURATION:PT15M")
        val result = IcsImport.parse(calendar(
            utc("20260927T160000Z"), utc("20260927T153000Z"), utc("20260913T153000Z"),
            utc("20260913T233000Z"), event(end = "DURATION:PT1H30M"),
        ), Semester(monday, 2))
        assertEquals(2, result.skipped)
        assertEquals(listOf(monday, monday, monday.plusDays(13)), result.lessons.map { it.date })
        assertEquals(listOf("07:30", "08:10", "23:30"), result.lessons.map { it.start.toString() })
        assertEquals(listOf("07:45", "09:40", "23:45"), result.lessons.map { it.end.toString() })
    }

    @Test fun deduplicatesAllNormalizedFieldsAfterZoneConversionAndSortsChronologically() {
        val result = preview(
            event("LOCATION:A"),
            event("location:A", " 物\u0000理 ", "dtstart:20260914T001000Z", "dtend:20260914T014000Z"),
            event("LOCATION:B"), event("LOCATION:A", "力学"),
            event("LOCATION:A", end = "DURATION:PT45M"), event("LOCATION:A"),
        )
        assertEquals(2, result.duplicates)
        assertEquals(0, result.skipped)
        assertEquals(4, result.lessons.size)
        assertEquals(LocalTime.of(8, 55), result.lessons.first().end)
        assertEquals(listOf("力学", "物理", "物理"), result.lessons.drop(1).map { it.name })
        assertEquals(listOf("A", "A", "A", "B"), result.lessons.map { it.place })
    }

    @Test fun repeatUsesSourceWallTimeThroughDaylightSavingChanges() {
        val result = preview(event(
            "RRULE:FREQ=WEEKLY;COUNT=2",
            start = "DTSTART;TZID=America/New_York:20261026T070000",
            end = "DTEND;TZID=America/New_York:20261026T083000",
        ))
        assertEquals(listOf("19:00", "20:00"), result.lessons.map { it.start.toString() })
        assertEquals(listOf("20:30", "21:30"), result.lessons.map { it.end.toString() })
    }

    @Test fun springForwardGapDoesNotConsumeCountInsideOrBeforeTeachingWindow() {
        val march = LocalDate.of(2027, 3, 1)
        fun weekly(extra: String = "") = event(
            "RRULE:FREQ=WEEKLY;COUNT=3$extra",
            start = "DTSTART;TZID=America/New_York:20270307T023000", end = "DURATION:PT30M",
        )
        fun parse(week: Long, extra: String = "") =
            IcsImport.parse(calendar(weekly(extra)), Semester(march.plusWeeks(week), 6)).lessons

        // March 14 has no 02:30 in New York. Starting later exercises both the skipped
        // pre-semester cycle and the initially scanned cycle in the source time zone.
        val dates = listOf(7, 21, 28).map(march::withDayOfMonth)
        assertEquals(dates, parse(0).map { it.date })
        assertEquals(listOf("15:30", "14:30", "14:30"), parse(0).map { it.start.toString() })
        assertEquals(dates.drop(1), parse(2).map { it.date })
        assertEquals(dates.takeLast(1), parse(3).map { it.date })
        assertEquals(dates.takeLast(1), parse(2, "\nEXDATE;TZID=America/New_York:20270321T023000").map { it.date })
        // With a two-week interval March 14 was never scheduled, so the gap changes nothing.
        assertEquals(listOf(LocalDate.of(2027, 4, 4)), parse(4, ";INTERVAL=2").map { it.date })
    }

    @Test fun countIncludesOccurrencesBeforeTermAndBeforeExclusionsInAPartialFirstWeek() {
        val result = preview(event(
            "RRULE:FREQ=WEEKLY;INTERVAL=2;BYDAY=WE,MO;COUNT=6\nEXDATE:20260921T081000",
            start = "DTSTART:20260826T081000", end = "DURATION:PT90M",
        ))
        assertEquals(listOf(monday.plusDays(9), monday.plusDays(21)), result.lessons.map { it.date })
    }

    @Test fun weekStartCanChangeWhichSundaysBelongToAnInterval() {
        val result = preview(event(
            "rrule:freq=weekly;interval=2;byday=mo,we,su;wkst=su;count=4",
            start = "DTSTART:20260916T081000", end = "DURATION:PT90M",
        ))
        assertEquals(listOf(2L, 13L, 14L, 16L).map(monday::plusDays), result.lessons.map { it.date })
    }

    @Test fun untilIncludesExactInstantOrFinalLocalDateAndStopsAtSemesterEnd() {
        fun dates(until: String) = preview(event("RRULE:FREQ=WEEKLY;UNTIL=$until")).lessons.map { it.date }
        val three = listOf(monday, monday.plusWeeks(1), monday.plusWeeks(2))
        assertEquals(three, dates("20260928T001000Z"))
        assertEquals(three, dates("20260928"))
        assertEquals(three, dates("20260928T081000"))
        assertEquals(three.take(2), dates("20260928T000959Z"))
        assertEquals(8, dates("20991231T235959Z").size)
    }

    @Test fun multipleExdatesUseTheirOwnZoneAndDateExclusionsUseTheEventsDate() {
        val result = preview(event(
            "RRULE:FREQ=WEEKLY;COUNT=6\nEXDATE:20260913T233000Z,20260920T233000Z\n" +
                "EXDATE;TZID=Asia/Shanghai:20260928T073000\nEXDATE;VALUE=DATE:20261004\nEXDATE:20261011T223000Z",
            start = "DTSTART:20260913T233000Z", end = "DURATION:PT1H",
        ))
        assertEquals(listOf(monday.plusWeeks(4), monday.plusWeeks(5)), result.lessons.map { it.date })
    }

    @Test fun skipDetachedOrCancelledSeriesAsAWholeAndKeepUnrelatedLessons() {
        val result = preview(
            event("UID:one\nRRULE:FREQ=WEEKLY"),
            event("UID:one\nRECURRENCE-ID:20260921T081000"),
            event("UID:two\nSTATUS:CANCELLED"),
            event("UID:two"),
            event("STATUS:cancelled"),
            event("UID:three"),
        )
        assertEquals(5, result.skipped)
        assertEquals(1, result.lessons.size)
        assertEquals(0, result.duplicates)
    }

    @Test fun malformedOrUnsupportedDataDoesNotImportPartOfTheEvent() {
        val bad = listOf(
            event(name = "   "), event(name = "a".repeat(513)), event("LOCATION:" + "b".repeat(513)),
            event(start = "DTSTART;VALUE=DATE:20260914"), event(start = "DTSTART:20260931T081000"),
            event(start = "DTSTART:20260914T241000"), event(start = "DTSTART:20260914T081005"),
            event(start = "DTSTART;TZID=Unknown/Place:20260914T081000"),
            event(end = "DTEND:20260914T081000"), event(end = "DTEND:20260915T001000"),
            event(end = "DTEND:20260914T070000"), event(end = ""), event(end = "DURATION:-PT15M"),
            event("DURATION:PT1H"), event("DTSTART:20260914T081000"), event("SUMMARY;ENCODING=BASE64:YQ=="),
            event("RRULE:FREQ=WEEKLY;COUNT=2\nEXDATE:20260914T081000,bad"),
            event("RDATE:20260923T081000"), event("EXRULE:FREQ=WEEKLY"),
            event("EXDATE:20260914T081000"),
        ) + listOf(
            "FREQ=DAILY", "FREQ=MONTHLY", "FREQ=WEEKLY;BYMONTHDAY=14", "FREQ=WEEKLY;BYDAY=-1MO",
            "FREQ=WEEKLY;BYDAY=TU", "FREQ=WEEKLY;INTERVAL=0", "FREQ=WEEKLY;INTERVAL=99999999999999",
            "FREQ=WEEKLY;COUNT=-1", "FREQ=WEEKLY;COUNT=1;UNTIL=20260914", "FREQ=WEEKLY;COUNT=1;COUNT=2",
        ).map { event("RRULE:$it") }
        val result = preview(*bad.toTypedArray(), event())
        assertEquals(bad.size, result.skipped)
        assertEquals(1, result.lessons.size)
        assertEquals(0, result.duplicates)
    }

    @Test fun badCalendarOrNoUsableLessonsNeverSucceedsOrLeaksInput() {
        val secret = "private summary"
        val good = event(name = secret)
        for (raw in listOf(
            "", "$secret\n$good", calendar(), calendar("METHOD:CANCEL", good), calendar(good).dropLast(3),
            calendar(good, "BEGIN:VEVENT"), calendar(good) + "\n" + calendar(good),
            calendar(event(name = secret, end = "")), calendar(event(name = secret, extra = "EXDATE:20260914T081000")),
        )) {
            val error = assertThrows(IllegalArgumentException::class.java) { IcsImport.parse(raw, semester) }
            assertFalse(error.message.orEmpty().contains(secret))
            assertNull(error.cause)
        }
    }

    @Test fun longRunningAndUnboundedEventsAreClippedToTheTeachingWindow() {
        val result = preview(
            event("RRULE:FREQ=WEEKLY", start = "DTSTART:19000101T081000", end = "DURATION:PT1H"),
            event("RRULE:FREQ=WEEKLY;COUNT=52", start = "DTSTART:19000101T081000", end = "DURATION:PT1H"),
            event("RRULE:FREQ=WEEKLY;INTERVAL=2147483647"),
        )
        assertEquals(9, result.lessons.size)
        assertEquals(1, result.skipped)
        assertEquals(monday, result.lessons.first().date)
        assertEquals(monday.plusWeeks(7), result.lessons.last().date)
    }

    @Test fun refusesOversizedFilesExpansionsAndLabelsWithoutReturningAPartialPreview() {
        val longTerm = Semester(monday, 60)
        val daily = "RRULE:FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR,SA,SU"
        fun reject(text: String) {
            val error = assertThrows(IllegalArgumentException::class.java) { IcsImport.parse(text, longTerm) }
            assertTrue(error.message.orEmpty().contains("过多"))
        }
        reject(calendar(event(), "DESCRIPTION:" + "x".repeat(1024 * 1024)))
        reject(calendar(*Array(2049) { event() }))
        // Filtering first would hide the overflow (16,800 candidates, 16,320 remaining).
        val exclusions = (0..11).joinToString(",") { monday.plusDays(it.toLong()).toString().replace("-", "") }
        reject(calendar(*Array(40) { event("$daily\nEXDATE;VALUE=DATE:$exclusions") }))
        reject(calendar(*Array(10) { event(daily, "课$it") }))
        reject(calendar(event(daily, "甲".repeat(381))))
        val large = event(daily, "甲".repeat(380))
        val result = IcsImport.parse(calendar(large, large), longTerm)
        assertEquals(420, result.lessons.size)
        assertEquals(420, result.duplicates)
    }
}
