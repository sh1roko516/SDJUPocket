package com.sh1roko.sdjupocket.features.schedule

import com.sh1roko.sdjupocket.data.model.*
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ScheduleWindowTest {
    private val monday = Semester.Legacy.firstMonday
    private val autumn = AcademicTerm.current(monday)
    private val cache = ScheduleIndex.Builder().apply {
        add(monday.toString(), 1, "第一节", "", "08:10", "09:40")
        add(monday.toString(), 1, "第二节", "", "10:00", "11:30")
    }.build()

    private fun source(
        rules: () -> List<ScheduleRule> = { emptyList() },
        read: (AcademicTerm) -> ScheduleIndex?,
    ) = object : ScheduleSource {
        override suspend fun cached(term: AcademicTerm, readOnly: Boolean): ScheduleLoadResult? {
            assertTrue(readOnly)
            return read(term)?.let { ScheduleLoadResult(it, 1L, true) }
        }
        override suspend fun cachedTermKeys() = error("Unexpected scan")
        override suspend fun rules() = rules.invoke()
    }

    @Test fun localWindowUsesItsOwnRulesEvenWhenSchoolRulesFail() = runBlocking {
        val hide = ScheduleRule(RuleKind.Hide, target = "第一节")
        val local = object : ScheduleSource by source({ error("school rules") }, { null }) {
            override suspend fun cached(term: AcademicTerm, readOnly: Boolean) =
                ScheduleLoadResult(cache, 1, true, origin = ScheduleOrigin.ICS, localRules = listOf(hide))
        }
        val window = readScheduleWindow(local, monday, true)
        assertEquals("第二节", window.entriesOn(monday)!!.single().name)
        assertEquals(ScheduleOrigin.ICS, window[monday]!!.origin)
    }

    @Test fun twoCalendarsWithIdenticalCourseNamesKeepIndependentRules() {
        val hide = ScheduleRule(RuleKind.Hide, target = "第二节")
        val school = ScheduleLoadResult(cache, 1, true)
        val local = school.copy(origin = ScheduleOrigin.MANUAL)
        assertEquals(1, ScheduleProjection(school, listOf(hide)).entriesOn(monday).size)
        assertEquals(2, ScheduleProjection(local, listOf(hide)).entriesOn(monday).size)
    }

    @Test fun emptyWindowDoesNotFetchRulesOrScanOtherSemesters() = runBlocking {
        val queries = mutableListOf<AcademicTerm>()
        val source = source({ error("Unexpected rules") }) { queries += it; null }
        val october = LocalDate.of(2026, 10, 12)
        assertNull(readScheduleWindow(source, october, true).entriesOn(october))
        assertEquals(listOf(autumn), queries)
        // September can still belong to the previous calendar. Probe each candidate exactly once.
        queries.clear()
        assertNull(readScheduleWindow(source, monday, true).entriesOn(monday))
        assertEquals(listOf(autumn, AcademicTerm(2025, 2)), queries)
    }

    @Test fun sameCalendarUsesOneQueryAndOneRuleSnapshot() = runBlocking {
        var reads = 0
        var revisions = 0
        val source = source({ revisions++; emptyList() }) { reads++; cache }
        val window = readScheduleWindow(source, monday, true)
        assertEquals("第二节", window.nextCourse(monday.atTime(8, 10))!!.name)
        assertNull(window.nextCourse(monday.atTime(10, 0)))
        assertEquals(1, reads)
        assertEquals(1, revisions)
    }

    @Test fun januaryCanBelongToEitherTeachingCalendar() = runBlocking {
        val start = LocalDate.of(2027, 1, 25)
        val early = ScheduleIndex.Builder(Semester(start, 16)).build()
        val spring = AcademicTerm(2026, 2)
        val source = source { if (it == spring) early else cache }
        val window = readScheduleWindow(source, start, false)
        assertEquals(spring, window.termFor(start))
        assertTrue(window.entriesOn(start)!!.isEmpty())
        val both = source { if (it == spring) early else ScheduleIndex.Builder(Semester(monday, 24)).build() }
        assertEquals(autumn, readScheduleWindow(both, start, false).termFor(start))
    }

    @Test fun readingRulesCannotSilentlyUnhideLessonsAfterFailureOrLogout() = runBlocking {
        for (problem in listOf(IllegalArgumentException(), CancellationException())) {
            val source = source({ throw problem }) { cache }
            assertSame(problem, runCatching { readScheduleWindow(source, monday, true) }.exceptionOrNull())
        }
    }
}
