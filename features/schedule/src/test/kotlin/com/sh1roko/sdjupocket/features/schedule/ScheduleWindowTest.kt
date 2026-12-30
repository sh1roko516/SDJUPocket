package com.sh1roko.sdjupocket.features.schedule

import com.sh1roko.sdjupocket.data.model.*
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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

    @Test fun dayAndWeekShareTheManualIndexAcrossConcurrentReads() = runBlocking {
        val rule = ScheduleRule(RuleKind.Add, weekday = 1, slot = 1, weeks = setOf(1, 2), name = "自习")
        val snapshot = ScheduleLoadResult(
            ScheduleIndex.Empty, 1, true, origin = ScheduleOrigin.MANUAL, localRules = listOf(rule),
        )
        val source = object : ScheduleSource by source({ error("school rules") }, { null }) {
            override suspend fun cached(term: AcademicTerm, readOnly: Boolean) = snapshot.takeIf { term == autumn }
        }
        val indexes = List(16) { i ->
            async(Dispatchers.Default) {
                val window = if (i % 2 == 0) readScheduleWeek(source, monday, false) else readScheduleWindow(source, monday, true)
                assertEquals("自习", window.entriesOn(monday)!!.single().name)
                window[monday]!!.rules
            }
        }.awaitAll()
        indexes.forEach { assertSame(indexes.first(), it) }
    }

    @Test fun replacingAnImportedSnapshotAtTheSameRevisionDoesNotCarryItsEdits() {
        val firstRoom = ScheduleRule(RuleKind.Edit, target = "第一节", place = "一楼")
        val old = ScheduleLoadResult(cache, 1, true, origin = ScheduleOrigin.ICS, localRules = listOf(firstRoom))
        val changed = old.copy(localRules = listOf(firstRoom.copy(place = "二楼")))
        fun read(snapshot: ScheduleLoadResult) = ScheduleProjection(snapshot, emptyList())
        val before = read(old)
        val after = read(changed)
        assertSame(before.rules, read(old).rules)
        assertNotSame(before.rules, after.rules)
        assertEquals("一楼", before.entriesOn(monday).first().place)
        assertEquals("二楼", after.entriesOn(monday).first().place)
        assertEquals("", read(changed.copy(localRules = emptyList())).entriesOn(monday).first().place)
    }

    @Test fun aCachedSchoolDocumentAlwaysUsesTheLatestIndependentRules() {
        val hide = ScheduleRule(RuleKind.Hide, target = "第一节")
        val document = ScheduleLoadResult(cache, 1, true)
        fun names(vararg edits: ScheduleRule) =
            ScheduleProjection(document, edits.toList()).entriesOn(monday).map { it.name }
        assertEquals(listOf("第一节", "第二节"), names())
        assertEquals(listOf("第二节"), names(hide))
        assertEquals(listOf("第一节"), names(hide.copy(target = "第二节")))
        assertEquals(listOf("第一节", "第二节"), names())
    }

    @Test fun emptyWindowDoesNotFetchRulesOrScanOtherSemesters() = runBlocking {
        val queries = mutableListOf<AcademicTerm>()
        val source = source({ error("Unexpected rules") }) { queries += it; null }
        val december = LocalDate.of(2026, 12, 7)
        assertNull(readScheduleWindow(source, december, true).entriesOn(december))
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

    @Test fun aLocalSemesterCanSpanTwoShortTermsWithoutReadingOlderCaches() = runBlocking {
        val profile = SchoolCalendar(
            "示例", "北校区", SchoolCalendar.Legacy.zone, SchoolCalendar.Legacy.slots,
            listOf(9, 11, 1, 3, 5, 7).map { TermStart(it, weeks = 8) },
        )
        val day = LocalDate.of(2027, 1, 4)
        val start = LocalDate.of(2026, 9, 7)
        val index = ScheduleIndex.Builder(Semester(start, 20), profile).build()
        val extra = ScheduleRule(RuleKind.Add, weekday = 1, slot = 1, weeks = setOf(18),
            term = start.toString(), name = "跨学期实训")
        val reads = mutableListOf<AcademicTerm>()
        val local = object : ScheduleSource {
            override val schoolCalendar = profile
            override suspend fun cachedTermKeys() = emptyList<String>()
            override suspend fun rules(): List<ScheduleRule> = error("local only")
            override suspend fun cached(term: AcademicTerm, readOnly: Boolean): ScheduleLoadResult? {
                assertTrue(readOnly)
                reads.add(term)
                if (term != profile.current(start)) return null
                return ScheduleLoadResult(index, 1L, true, origin = ScheduleOrigin.MANUAL, localRules = listOf(extra))
            }
        }
        val window = readScheduleWeek(local, day, false)
        assertEquals(listOf(3, 2, 1).map { AcademicTerm(2026, it) }, reads)
        assertEquals("跨学期实训", window.entriesOn(day)!!.single().name)
        assertEquals(setOf(profile.current(start), profile.current(day), AcademicTerm(2026, 2)),
            ScheduleDays(day, setOf(0), true, profile).relevantTerms(window).filter { it.startYear == 2026 }.toSet())
    }

    @Test fun thirtyWeekCalendarsCanExtendIntoSpringOrLateAutumn() = runBlocking {
        for (monday in listOf(LocalDate.of(2026, 10, 26), LocalDate.of(2027, 4, 26))) {
            val term = if (monday.monthValue == 10) autumn else AcademicTerm(2026, 2)
            val last = monday.plusWeeks(29).plusDays(6)
            val index = ScheduleIndex.Builder(Semester(monday, 30)).build()
            val window = readScheduleWindow(source { if (it == term) index else null }, last, true)
            assertEquals(term, window.termFor(last))
            assertTrue(window[last]!!.covers(last))
        }
    }

    @Test fun weeklyGridLoadsEachTermOnceAndAppliesEachDaysOwnRules() = runBlocking {
        val aug = LocalDate.of(2026, 8, 31)
        val sep = aug.plusDays(1)
        val spring = AcademicTerm(2025, 2)
        val springStart = LocalDate.of(2026, 2, 23)
        val late = ScheduleIndex.Builder(Semester(springStart, 30)).apply {
            add(aug.toString(), 28, "春季课", "", "08:10", "09:40")
            add(sep.toString(), 28, "旧学期", "", "08:10", "09:40")
        }.build()
        val early = ScheduleIndex.Builder(Semester(aug, 18)).apply {
            add(sep.toString(), 1, "新学期", "", "08:10", "09:40")
        }.build()
        val reads = mutableListOf<AcademicTerm>()
        var rules = 0
        val source = source({ rules++; emptyList() }) { term ->
            reads += term
            if (term == spring) late else early
        }
        for (date in listOf(aug, sep, aug.plusDays(6))) {
            reads.clear()
            val week = readScheduleWeek(source, date, includeTomorrow = true)
            assertEquals(listOf(spring, autumn), reads)
            assertEquals("春季课", week.entriesOn(aug)!!.single().name)
            assertEquals("新学期", week.entriesOn(sep)!!.single().name)
        }
        assertEquals(3, rules)
    }

    @Test fun sundayReadsTheFollowingTermOnlyIfTheNextLessonNeedsIt() = runBlocking {
        val sunday = LocalDate.of(2025, 8, 31)
        val old = AcademicTerm.current(sunday)
        val next = AcademicTerm.current(sunday.plusDays(1))
        val spring = ScheduleIndex.Builder(Semester(LocalDate.of(2025, 2, 24), 27)).build()
        val reads = mutableListOf<AcademicTerm>()
        val source = source { term ->
            reads += term
            if (term == old) spring else null
        }
        readScheduleWeek(source, sunday, includeTomorrow = false)
        assertEquals(listOf(old), reads)
        reads.clear()
        val withNext = readScheduleWeek(source, sunday, includeTomorrow = true)
        assertEquals(listOf(old, next), reads)
        assertNull(withNext.entriesOn(sunday.plusDays(1)))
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

    @Test fun schoolRuleFailureDoesNotDisableNeighbouringLocalCalendar() = runBlocking {
        val date = LocalDate.of(2026, 8, 31)
        val spring = ScheduleIndex.Builder(Semester(LocalDate.of(2026, 3, 2), 28)).build()
        val early = ScheduleIndex.Builder(Semester(date, 18)).build()
        val mixed = object : ScheduleSource by source({ error("unreadable") }, { null }) {
            override suspend fun cached(term: AcademicTerm, readOnly: Boolean) =
                if (term == autumn) ScheduleLoadResult(early, 1, true, origin = ScheduleOrigin.ICS)
                else ScheduleLoadResult(spring, 1, true)
        }
        val result = readScheduleWindow(mixed, date, true)
        assertNull(result[date])
        assertEquals(ScheduleOrigin.ICS, result[date.plusDays(1)]!!.origin)
    }

    @Test fun readingRulesCannotSilentlyUnhideLessonsAfterFailureOrLogout() = runBlocking {
        for (problem in listOf(IllegalArgumentException(), CancellationException())) {
            val source = source({ throw problem }) { cache }
            assertSame(problem, runCatching { readScheduleWindow(source, monday, true) }.exceptionOrNull())
        }
    }
}
