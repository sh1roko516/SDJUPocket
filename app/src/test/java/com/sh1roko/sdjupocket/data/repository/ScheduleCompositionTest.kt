package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.local.ScheduleRuleEdit
import com.sh1roko.sdjupocket.data.model.*
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin.*
import com.sh1roko.sdjupocket.extensions.displayWeek
import com.sh1roko.sdjupocket.features.schedule.ImportedLesson
import com.sh1roko.sdjupocket.features.schedule.ScheduleDays
import com.sh1roko.sdjupocket.features.schedule.readScheduleWindow
import com.sh1roko.sdjupocket.ui.screen.mergedCell
import com.sh1roko.sdjupocket.ui.screen.weekDays
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleUiState
import com.sh1roko.sdjupocket.ui.viewmodel.describe
import com.sh1roko.sdjupocket.ui.viewmodel.preview
import java.time.LocalTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ScheduleCompositionTest {
    private val semester = Semester.Legacy
    private val monday = semester.firstMonday
    private val term = AcademicTerm(2026, 1)
    private val add = ScheduleRule(RuleKind.Add, name = "代数", place = "A", weekday = 1, slot = 1,
        weeks = setOf(2), note = "自己的备注", term = monday.minusWeeks(1).toString())
    private val manual = LocalTimetable(Semester(monday.minusWeeks(1), 2), rules = listOf(add))
    private val imported = ImportedLesson(monday, "实验", "B", LocalTime.of(9, 30), LocalTime.of(10, 20))
    private val data = LocalSchedules(MANUAL, manual, LocalTimetable(semester, listOf(imported)), listOf(ICS, SCHOOL))
    private val school = ScheduleLoadResult(ScheduleIndex.Builder(semester).apply {
        add(monday.toString(), 1, "代数", "A", "08:10", "09:40")
        add(monday.toString(), 1, "写作", "C", "10:20", "11:00")
    }.build(), 89L, true)
    private val providers = ScheduleProviders.Default

    @Test fun byDateAndRealTimePreservesRulesPriorityAndOriginalWeeks() {
        val result = LocalSnapshot(100, data).compose(school)!!
        val projected = ScheduleProjection(result, emptyList())
        assertEquals(89L, result.updatedAt)
        assertTrue(projected.hasSchoolData && projected.includesSchool)
        assertEquals(19, projected.calendar.teachingWeeks)
        assertEquals(3, projected.rules.lessonCount(projected.schedule, monday))
        val state = ScheduleUiState(loaded = true, rulesReady = true, combined = result, origin = result.origin,
            schedule = result.schedule, rules = projected.rules, sourceRevision = result.sourceRevision)
        val lessons = state.mergedCell(monday, 1)
        assertEquals(listOf("代数", "实验", "写作"), lessons.map { it.entry.name })
        assertEquals(listOf(true, true, false), lessons.map { it.conflict })
        assertTrue(lessons.all { it.entry.weekIndex == 2 })
        assertEquals("自己的备注", lessons.first().entry.note)
        assertEquals(mapOf(MANUAL to 2, SCHOOL to 1), lessons.first().originals.mapValues { it.value.weekIndex })
        assertEquals(100L, state.forSource(SCHOOL)!!.sourceRevision)
        assertEquals(semester, state.forSource(SCHOOL)!!.semester)
        assertEquals(add, state.forSource(MANUAL)!!.rules.items.single())
        val cell = result.schedule.weekDays(2, projected.rules).first().cells.first()
        assertEquals(lessons.map { it.entry }, cell.entries)
        assertEquals(2, cell.span)
        val local = ScheduleWindow(mapOf(term to projected))
        assertEquals(lessons.first().entry, local.nextCourse(monday.atTime(8, 0)))
        assertEquals(setOf(term), ScheduleDays(monday, setOf(0), false).schoolTerms(local))
    }

    @Test fun reorderChangesPreferredDetailsAndHideOnlyTouchesItsOwner() {
        val reversed = providers.apply(data, SourceEdit.Arrange(listOf(SCHOOL, MANUAL, ICS)))
        val result = LocalSnapshot(20, reversed).compose(school)!!
        fun first(vararg rules: ScheduleRule) = ScheduleProjection(result, rules.toList()).rules.merged!!.mergedOn(monday).first()
        val lesson = first()
        assertNull(lesson.entry.customId)
        val hide = ScheduleRule.forCourse(lesson.originals.getValue(SCHOOL), RuleKind.Hide, false)
        assertEquals(setOf(MANUAL), first(hide).originals.keys)
        assertEquals(add.customId, first(hide).entry.customId)
        val hidden = ScheduleRule.forCourse(school.schedule.entriesOn(monday.toString()).last(), RuleKind.Hide, true)
        val week = ScheduleWindow(mapOf(term to ScheduleProjection(result, listOf(hide, hidden)))).displayWeek(monday)
        assertEquals(listOf("代数", "实验"), week.days.first().items.map { it.name })
        assertFalse(week.days.first().partial)
        assertTrue(week.days.last().known && week.days.last().items.isEmpty())
        assertEquals(2, school.schedule.size)
        assertEquals(add, reversed.manual!!.rules.single())
    }

    @Test fun missingSchoolKeepsLocalsAndCacheRefreshThenAddsOneLayer() {
        val snapshot = LocalSnapshot(100, data.copy(active = SCHOOL, overlays = listOf(MANUAL, ICS)))
        val partial = snapshot.result!!
        assertNotNull(partial.error)
        assertTrue(partial.includesSchool && !partial.hasSchoolData)
        val week = ScheduleWindow(mapOf(term to ScheduleProjection(partial, emptyList()))).displayWeek(monday)
        assertTrue(week.days.first().partial)
        assertEquals(listOf("代数", "实验"), week.days.first().items.map { it.name })
        assertEquals(listOf("代数", "实验"), ScheduleProjection(partial, emptyList()).entriesOn(monday).map { it.name })
        assertEquals(3, ScheduleProjection(snapshot.compose(school)!!, emptyList()).entriesOn(monday).size)
        val localOnly = LocalSnapshot(100, data.copy(overlays = listOf(ICS)))
        assertFalse(localOnly.includesSchool)
        assertFalse(localOnly.compose(school)!!.hasSchoolData)
        assertEquals(2, ScheduleProjection(localOnly.result!!, emptyList()).entriesOn(monday).size)
    }

    @Test fun catalogCannotSilentlySubstituteAnOverlayOrDeleteItWhileSelected() {
        val limited = ScheduleProviders(ScheduleProvider.School.registration(), ScheduleProvider.Manual.registration())
        assertThrows(UnavailableScheduleProvider::class.java) { LocalSnapshot(7, data, providers = limited).result }
        val view = ScheduleInventory(7, data, school.schedule, limited).describe(term)
        assertEquals(data.order, view.order)
        assertNotNull(view.choices.single { it.origin == ICS }.unavailable)
        assertTrue(view.choices.none { it.canRemove })
        assertThrows(IllegalArgumentException::class.java) { providers.apply(data, SourceEdit.Remove(ICS)) }
        assertThrows(IllegalArgumentException::class.java) { providers.apply(data, SourceEdit.Arrange(listOf(ICS, ICS))) }
        val replaced = providers.apply(data, SourceEdit.Import(semester, listOf(imported.copy(name = "选修"))))
        assertEquals(data.order, replaced.order)
        assertEquals(listOf(MANUAL), limited.apply(data, SourceEdit.Select(MANUAL)).order)
    }

    @Test fun tableJoinsWithoutReorderingAndKeepsRulesSeparateFromIcs() = runBlocking {
        val joined = providers.apply(data, SourceEdit.ImportTable(semester, listOf(imported)))
        assertEquals(data.order + TABLE, joined.order)
        val preview = ScheduleInventory(100, joined, school.schedule)
            .preview(joined.order, SchoolCalendar.Legacy, emptyList(), null, 3)
        assertEquals(3, preview.total)
        assertEquals(2, preview.duplicates)
        val hide = ScheduleRule(RuleKind.Hide, target = imported.name, term = monday.toString())
        val changed = joined.withRule(TABLE, ScheduleRuleEdit(null, hide))
        val result = LocalSnapshot(100, changed).compose(school)!!
        val lessons = ScheduleProjection(result, emptyList()).rules.merged!!.mergedOn(monday)
        assertEquals(setOf(ICS), lessons.single { it.entry.name == imported.name }.originals.keys)
        assertEquals(data.ics, changed.ics)
        assertEquals(data.manual, changed.manual)
        val restored = providers.apply(changed, SourceEdit.Arrange(data.order))
        assertEquals(data, providers.apply(restored, SourceEdit.Remove(TABLE)))
    }

    @Test fun gapBetweenLayersStillAdmitsTheAdjacentCalendar() = runBlocking {
        val local = LocalSchedules(MANUAL, LocalTimetable(Semester(monday.minusWeeks(3), 1)),
            LocalTimetable(Semester(monday.plusWeeks(3), 1), listOf(imported.copy(date = monday.plusWeeks(3)))), listOf(ICS))
        val adjacent = AcademicTerm(2025, 2)
        val source = object : ScheduleSource {
            override suspend fun cached(term: AcademicTerm, readOnly: Boolean): ScheduleLoadResult? = when (term) {
                adjacent -> school
                this@ScheduleCompositionTest.term -> LocalSnapshot(15, local).result
                else -> null
            }
            override suspend fun cachedTermKeys() = emptyList<String>()
            override suspend fun rules() = emptyList<ScheduleRule>()
        }
        assertEquals(adjacent, readScheduleWindow(source, monday, false).termFor(monday))
    }

    @Test fun unreadableSchoolRulesDoNotLeakSchoolOrHideLocals() = runBlocking {
        val source = object : ScheduleSource {
            override suspend fun cached(term: AcademicTerm, readOnly: Boolean) = LocalSnapshot(15, data).compose(school)
            override suspend fun cachedTermKeys() = emptyList<String>()
            override suspend fun rules(): List<ScheduleRule> = error("storage unavailable")
        }
        val view = readScheduleWindow(source, monday, false)[monday]!!
        assertTrue(view.schoolRulesMissing)
        assertEquals(listOf("代数", "实验"), view.entriesOn(monday).map { it.name })
        assertEquals(listOf(MANUAL, ICS), view.rules.merged!!.layers.map { it.origin })
    }

    @Test fun previewCountsBothSidesOfConflictsEvenWhenSwitchingBackToOneSource() = runBlocking {
        val calendar = SchoolCalendar.Legacy
        val inventory = ScheduleInventory(100, data, school.schedule)
        val all = inventory.preview(data.order, calendar, emptyList(), null, 3)
        assertEquals(3, all.total)
        assertEquals(1, all.duplicates)
        assertEquals(2, all.conflicts)
        assertTrue(all.missing.isEmpty())
        val partial = inventory.copy(school = null).preview(data.order, calendar, emptyList(), null, null)
        assertEquals(2, partial.total)
        assertEquals(0, partial.duplicates)
        assertEquals(2, partial.conflicts)
        assertEquals(listOf(SCHOOL), partial.missing)
        val pair = data.ics!!.copy(lessons = listOf(imported, imported.copy(name = "另一门课")))
        val single = inventory.copy(data = data.copy(ics = pair)).preview(listOf(ICS), calendar, emptyList(), null, null)
        assertEquals(2, single.conflicts)
        assertEquals(2, single.total)
        assertTrue(single.missing.isEmpty())
    }

    @Test fun outOfBoundsCalendarFailsRatherThanTruncating() {
        val remote = school.copy(schedule = ScheduleIndex.Builder(Semester(monday, 60)).build())
        assertThrows(ScheduleSourceProblem::class.java) { LocalSnapshot(10, data).compose(remote) }
    }
}
