package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.RuleKind
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleRules
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.features.schedule.ImportedLesson
import java.time.LocalDate
import java.time.LocalTime
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSchedulesTest {
    private val term = AcademicTerm(2026, 1)
    private val semester = Semester(LocalDate.of(2026, 9, 7), 18)
    private val lesson = ImportedLesson(
        semester.mondayOf(2), "实验 [A] / \"B\"", "1#楼", LocalTime.of(9, 5), LocalTime.of(10, 25),
    )
    private val addition = ScheduleRule(
        RuleKind.Add, name = "自习", term = semester.firstMonday.toString(), weekday = 1, slot = 2, weeks = setOf(2, 4),
    )
    private val manual = LocalTimetable(semester, rules = listOf(addition))
    private val ics = LocalTimetable(semester, listOf(lesson))
    private val codec = LocalSchedulesCodec

    @Test fun sourcesRoundTripIndependentlyAndStayOpaqueToLegacyDayReaders() {
        assertEquals("local.v1:2026-2027-1", codec.key(term))
        assertNull(AcademicTerm.parseKey(codec.key(term)))
        val rename = ScheduleRule(RuleKind.Edit, target = lesson.name, name = "实验", term = addition.term)
        for (origin in ScheduleOrigin.entries) {
            val data = LocalSchedules(origin, manual, ics.copy(rules = listOf(rename)), table = ics)
            val raw = codec.encode(term, data)
            val root = JSONObject(raw)
            assertFalse(root.keys().asSequence().any { root.get(it) is JSONArray })
            assertEquals(data, codec.decode(term, raw))
        }
        assertEquals(LocalSchedules(), codec.decode(term, codec.encode(term, LocalSchedules())))
    }

    @Test fun rejectsControlAndPaddedTableCellsOnRestoreWithoutRewritingLegacyCalendars() {
        val source = LocalSchedules(ScheduleOrigin.TABLE, table = ics)
        for (bad in listOf(" 实验", "实验\u202E", "实验\n结束", "实验\u0000")) {
            val raw = JSONObject(codec.encode(term, source))
            raw.getJSONObject("table").getJSONArray("lessons").getJSONArray(0).put(1, bad)
            assertThrows(IllegalArgumentException::class.java) { codec.decode(term, raw.toString()) }
        }
    }

    @Test fun indexesKeepActualTimesAndEmptyWeeksAndLeaveRulesForProjection() {
        val manualIndex = manual.index()
        assertEquals(0, manualIndex.size)
        val manualRules = ScheduleRules(manual.rules, semester)
        assertEquals("自习", manualRules.entriesOn(manualIndex, lesson.date).single().name)
        val imported = ics.index()
        assertEquals(18, imported.totalWeeks)
        val entry = imported.entriesOn(lesson.date.toString()).single()
        assertEquals(2, entry.weekIndex)
        assertEquals("09:05", entry.startTime)
        assertEquals("10:25", entry.endTime)
        assertEquals(lesson.place, entry.place)
    }

    @Test fun rejectsUnavailableActiveSourceOrMisplacedLessons() {
        for (data in listOf(
            LocalSchedules(ScheduleOrigin.ICS, manual = manual),
            LocalSchedules(ScheduleOrigin.MANUAL, ics = ics),
            LocalSchedules(manual = ics),
            LocalSchedules(ics = manual),
            LocalSchedules(ScheduleOrigin.TABLE, ics = ics),
            LocalSchedules(table = manual),
            LocalSchedules(table = ics.copy(lessons = listOf(lesson, lesson))),
            LocalSchedules(table = ics.copy(lessons = listOf(lesson.copy(place = "A".repeat(161))))),
        )) invalid { codec.encode(term, data) }
        val raw = codec.encode(term, LocalSchedules(ScheduleOrigin.ICS, ics = ics))
        invalid { codec.decode(term, JSONObject(raw).apply { remove("ics") }.toString()) }
    }

    @Test fun requiresCorrectTermCalendarAndRuleOwnershipEvenOnInactiveSources() {
        val data = LocalSchedules(manual = manual, ics = ics)
        val spring = AcademicTerm(2026, 2)
        val raw = codec.encode(term, data)
        invalid { codec.encode(spring, data) }
        invalid { codec.decode(spring, raw) }
        invalid { codec.decode(spring, raw.replace(term.key, spring.key)) }
        invalid { codec.decode(term, raw.replace("2026-09-07", "2026-09-08")) }
        invalid { codec.encode(term, data.copy(manual = manual.copy(semester = semester.copy(teachingWeeks = 31)))) }
        for (rules in listOf(
            listOf(addition, addition.copy(name = "重复")),
            listOf(addition.copy(term = semester.mondayOf(2).toString())),
            listOf(addition.copy(weeks = setOf(19))),
        )) invalid { codec.encode(term, data.copy(manual = manual.copy(rules = rules))) }
    }

    @Test fun acceptsLastSundayAndRejectsOutOfRangeDatesTextAndTimes() {
        fun encode(row: ImportedLesson) = codec.encode(term, LocalSchedules(ics = ics.copy(lessons = listOf(row))))
        val last = semester.mondayOf(19).minusDays(1)
        val limit = lesson.copy(date = last, name = "课".repeat(512), place = "室".repeat(512))
        assertEquals(limit, codec.decode(term, encode(limit)).ics?.lessons?.single())
        for (bad in listOf(
            lesson.copy(date = semester.firstMonday.minusDays(1)),
            lesson.copy(date = last.plusDays(1)),
            lesson.copy(name = "  "),
            lesson.copy(name = "课".repeat(513)),
            lesson.copy(place = "室".repeat(513)),
            lesson.copy(end = lesson.start),
            lesson.copy(end = LocalTime.MIDNIGHT),
            lesson.copy(start = lesson.start.plusSeconds(1)),
            lesson.copy(end = lesson.end.plusNanos(1)),
        )) invalid { encode(bad) }
        invalid { codec.decode(term, encode(lesson).replace("09:05", "09:05:00")) }
    }

    @Test fun boundsLessonCountAndUtf8Bytes() {
        fun encode(rows: List<ImportedLesson>) = codec.encode(term, LocalSchedules(ics = ics.copy(lessons = rows)))
        val rows = List(4096) { lesson.copy(name = "课程$it") }
        assertEquals(rows, codec.decode(term, encode(rows)).ics?.lessons)
        invalid { encode(rows + lesson) }
        invalid { encode(List(700) { lesson.copy(place = "室".repeat(512)) }) }
        invalid { codec.decode(term, " ".repeat(1024 * 1024) + encode(listOf(lesson))) }
    }

    @Test fun malformedInputAndAdditionalPrivateFieldsAreRejectedWithoutEchoingData() {
        val raw = codec.encode(term, LocalSchedules(manual = manual))
        val secret = "content://private/file.ics"
        for (bad in listOf(
            raw + secret,
            raw.replace("SCHOOL", secret),
            JSONObject(raw).put("uri", secret).toString(),
            JSONObject(raw).apply { getJSONObject("manual").put("source", "BEGIN:VCALENDAR") }.toString(),
            JSONObject(raw).apply { getJSONObject("manual").put("rules", JSONArray().put("AAAA")) }.toString(),
            "[".repeat(10_000) + secret,
        )) {
            val error = invalid { codec.decode(term, bad) }
            assertTrue(secret !in error.message.orEmpty())
            assertNull(error.cause)
        }
    }

    private fun invalid(block: () -> Unit) = assertThrows(IllegalArgumentException::class.java) { block() }
}
