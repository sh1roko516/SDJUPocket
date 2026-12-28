package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.automation.courseReminders
import com.sh1roko.sdjupocket.data.model.*
import com.sh1roko.sdjupocket.features.schedule.ScheduleCapabilities
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ReadSource
import com.sh1roko.sdjupocket.modules.SourceSelection
import com.sh1roko.sdjupocket.widget.WidgetAgenda
import com.sh1roko.sdjupocket.platform.runtime.Problem
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ScheduleHostTest {
    private val monday = Semester.Legacy.firstMonday
    private val autumn = AcademicTerm.current(monday)
    private val cache = """
        BEGIN:VCALENDAR
        VERSION:2.0
        BEGIN:VEVENT
        DTSTART:20260914T100000
        DTEND:20260914T113000
        SUMMARY:基础课
        END:VEVENT
        BEGIN:VEVENT
        DTSTART:20260914T081000
        DTEND:20260914T094000
        SUMMARY:隐藏课
        END:VEVENT
        BEGIN:VEVENT
        DTSTART:20260915T081000
        DTEND:20260915T094000
        SUMMARY:第二天
        END:VEVENT
        END:VCALENDAR
    """.trimIndent()

    /** Test adapter for floating campus-local VEVENTs. The application never accepts arbitrary ICS input. */
    private class Fixture(
        calendar: String,
        private val semester: Semester = Semester.Legacy,
        private val rows: List<ScheduleRule> = emptyList(),
    ) : ScheduleSource {
        val reads = mutableListOf<Pair<AcademicTerm, Boolean>>()
        var ruleQueries = 0
        val term = AcademicTerm.current(semester.firstMonday)
        private val dateTime = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss")
        val data = ScheduleIndex.Builder(semester).apply {
            for (event in calendar.split("BEGIN:VEVENT").drop(1)) {
                val fields = event.substringBefore("END:VEVENT").trim().lines()
                    .associate { it.substringBefore(':') to it.substringAfter(':') }
                val start = LocalDateTime.parse(fields.getValue("DTSTART"), dateTime)
                val end = LocalDateTime.parse(fields.getValue("DTEND"), dateTime)
                add(start.toLocalDate().toString(), semester.weekOf(start.toLocalDate()),
                    fields.getValue("SUMMARY"), "", start.toLocalTime().toString(), end.toLocalTime().toString())
            }
        }.build()
        override suspend fun rules() = rows.also { ruleQueries++ }
        override suspend fun cachedTermKeys() = listOf(term.key)
        override suspend fun cached(term: AcademicTerm, readOnly: Boolean): ScheduleLoadResult? {
            reads += term to readOnly
            return if (term == this.term) ScheduleLoadResult(data, 42L, true) else null
        }
    }

    private suspend fun useReader(
        source: ScheduleSource,
        refresh: ScheduleRefresh? = null,
        block: suspend ScheduleService.() -> Unit,
    ) {
        val runtime = scheduleRuntime(source, refresh)
        try {
            if (refresh == null) {
                val missing = runtime.diagnostics.single()
                assertEquals(Problem.MISSING, missing.problem)
                assertTrue(missing.optional)
                assertEquals(ScheduleCapabilities.refreshNeed, missing.need)
            } else {
                assertTrue(runtime.diagnostics.isEmpty())
            }
            val account = runtime.app.child()
            val service = account.service(Builtin.ScheduleData.id, ScheduleCapabilities.reader)
            assertSame(service, account.service(Builtin.ScheduleData.id, ScheduleCapabilities.reader))
            service.block()
        } finally {
            runtime.app.close()
        }
    }

    @Test fun offlineSourceUsesSameContractForScreenAndLocalReaders() = runBlocking {
        val source = Fixture(cache, rows = listOf(
            ScheduleRule(RuleKind.Hide, target = "隐藏课"),
            ScheduleRule(RuleKind.Edit, target = "基础课", name = "重命名"),
            ScheduleRule(RuleKind.Add, name = "自习", weekday = 1, slot = 3, weeks = setOf(1)),
        ))
        useReader(source) {
            assertTrue(source.reads.isEmpty())
            val window = localWindow(monday)
            assertEquals(listOf(autumn to true), source.reads)
            assertEquals(1, source.ruleQueries)
            assertEquals(listOf("重命名", "自习"), window.entriesOn(monday)!!.map { it.name })
            assertEquals("重命名", window.nextCourse(monday.atTime(8, 0))!!.name)
            assertEquals("自习", window.nextCourse(monday.atTime(10, 0))!!.name)
            assertEquals("第二天", window.nextCourse(monday.atTime(23, 59))!!.name)
            assertSame(source.data, loadCached(autumn)!!.schedule)
            assertEquals(listOf(autumn.key), cachedTermKeys())
            assertSame(source.data, refresh(autumn).schedule)
            val screen = ScheduleRules(rules(), source.data.semester)
            assertEquals(window.entriesOn(monday), screen.entriesOn(source.data, monday).sortedBy { it.startTime })
            assertEquals(listOf(autumn to true, autumn to false, autumn to false), source.reads)
        }
    }

    @Test fun nextTermCanSupplyTomorrowIndependently() = runBlocking {
        val start = LocalDate.of(2027, 2, 1)
        val source = Fixture(cache.replace("20260914", "20270201").replace("20260915", "20270202"), Semester(start, 18))
        useReader(source) {
            val last = start.minusDays(1)
            assertNull(localWindow(last, includeTomorrow = false)[last])
            // Only use the adjacent term when its calendar actually covers the requested day.
            assertEquals(listOf(autumn to true, source.term to true), source.reads)
            source.reads.clear()
            val window = localWindow(last)
            assertNull(window.entriesOn(last))
            assertEquals("隐藏课", window.nextCourse(last.atTime(23, 59))!!.name)
            assertEquals(listOf(autumn, source.term), source.reads.map { it.first })
        }
    }

    @Test fun realTeachingWeekOverridesCalendarMonth() = runBlocking {
        val start = LocalDate.of(2026, 8, 31)
        val source = Fixture(cache.replace("20260914", "20260831").replace("20260915", "20260901"), Semester(start, 18))
        useReader(source) {
            val window = localWindow(start)
            assertEquals("隐藏课", window.nextCourse(start.atStartOfDay())!!.name)
            assertEquals("第二天", window.nextCourse(start.atTime(19, 0))!!.name)
            assertEquals(2, source.reads.size)
            assertEquals(1, source.ruleQueries)
        }
    }

    @Test fun switchingAndRollbackKeepScreenWidgetPluginAndReminderOnTheSameSource() = runBlocking {
        val moment = monday.atTime(7, 0)
        val now = moment.atZone(campusTimeZone).toInstant().toEpochMilli()
        val calendar = Fixture(cache)
        val primary = ScheduleIndex.Builder().apply {
            add(monday.toString(), 1, "校园课表", "A", "08:10", "09:40")
        }.build()
        val choices = SourceSelection<AcademicTerm, ScheduleLoadResult>(
            listOf(
                ReadSource("campus") { ScheduleLoadResult(primary, now, true) },
                ReadSource("ics") { checkNotNull(calendar.cached(it, true)).copy(updatedAt = now) },
                ReadSource("invalid") { error("Invalid calendar") },
            ), defaultId = "campus",
        )
        val selected = object : ScheduleSource by calendar {
            override suspend fun cached(term: AcademicTerm, readOnly: Boolean) = choices.read(term)
        }
        try {
            useReader(selected) {
                suspend fun checkAll(expected: String, reminderCount: Int) {
                    val screen = checkNotNull(loadCached(autumn)).schedule
                    val window = localWindow(monday)
                    val current = checkNotNull(window[monday])
                    assertSame(screen, current.schedule)
                    assertEquals(expected, current.entriesOn(monday).first().name)
                    assertEquals(expected, WidgetAgenda.from(screen, current.rules, moment).next!!.name)
                    assertEquals(expected, window.nextCourse(moment)!!.name)
                    assertEquals(reminderCount, courseReminders(now, window)!!.size)
                }
                checkAll("校园课表", 1)
                choices.select("ics", autumn)
                checkAll("隐藏课", 3)
                assertTrue(runCatching { choices.select("invalid", autumn) }.isFailure)
                checkAll("隐藏课", 3)
                choices.select("campus", autumn)
                checkAll("校园课表", 1)
            }
        } finally {
            choices.close()
        }
    }

    @Test fun replacingSourceDoesNotShareAccountResultsOrCallRefreshInBackground() = runBlocking {
        val first = Fixture(cache)
        val second = Fixture("BEGIN:VCALENDAR\nEND:VCALENDAR")
        var requests = 0
        useReader(first, ScheduleRefresh { requests++; ScheduleLoadResult(first.data, 123L, false) }) {
            assertNotNull(localWindow(monday).nextCourse(monday.atStartOfDay()))
            assertEquals(0, requests)
            assertFalse(refresh(autumn).fromCache)
            assertEquals(1, requests)
        }
        useReader(second) {
            val window = localWindow(monday)
            assertTrue(window.entriesOn(monday)!!.isEmpty())
            assertNull(window.nextCourse(monday.atStartOfDay()))
        }
        useReader(first) {
            assertEquals("隐藏课", localWindow(monday).nextCourse(monday.atStartOfDay())!!.name)
        }
    }
}
