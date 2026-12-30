package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.features.schedule.ImportedLesson
import com.sh1roko.sdjupocket.ui.viewmodel.describe
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class ScheduleProvidersTest {
    private val term = AcademicTerm(2026, 1)
    private val semester = Semester(LocalDate.of(2026, 9, 7), 18)
    private val lesson = ImportedLesson(semester.firstMonday, "算法", "实验室", LocalTime.of(9, 0), LocalTime.of(10, 0))
    private val providers = ScheduleProviders.Default
    private val manual = providers.apply(LocalSchedules(), SourceEdit.CreateManual(semester))
    private val imported = providers.apply(manual, SourceEdit.Import(semester, listOf(lesson)))

    @Test fun existingChoiceAndDocumentsSurviveReorderingOpeningAndDeletingAnInactiveSource() {
        val reversed = ScheduleProviders(
            ScheduleProvider.Table.registration(), ScheduleProvider.Ics.registration(),
            ScheduleProvider.Manual.registration(), ScheduleProvider.School.registration(),
        )
        val codec = LocalSchedulesCodec
        val saved = codec.decode(term, codec.encode(term, imported))
        val change = ScheduleRevisions.start().record(setOf(term.key))[term]
        val view = ScheduleInventory(3, saved, null, reversed, change).describe(term)
        assertSame(change, view.change)
        assertEquals(ScheduleOrigin.entries.reversed(), view.choices.map { it.origin })
        assertEquals(listOf(ScheduleOrigin.MANUAL), view.choices.filter { it.canRemove }.map { it.origin })
        assertEquals(ScheduleOrigin.ICS, view.active)
        assertTrue(view.choices.single { it.origin == ScheduleOrigin.ICS }.canReplace)
        assertEquals(1, LocalSnapshot(3, saved, providers = reversed).result!!.schedule.size)
        val switched = reversed.apply(saved, SourceEdit.Select(ScheduleOrigin.MANUAL))
        assertEquals(0, LocalSnapshot(4, switched, providers = reversed).result!!.schedule.size)
        assertEquals(saved, reversed.apply(switched, SourceEdit.Select(ScheduleOrigin.ICS)))
        assertEquals(manual, reversed.apply(switched, SourceEdit.Remove(ScheduleOrigin.ICS)))
        val selected = reversed.apply(saved, SourceEdit.Select(ScheduleOrigin.SCHOOL))
        assertNull(LocalSnapshot(5, selected, providers = reversed).result)
    }

    @Test fun setupAndRemovalAreEnforcedOutsideThePicker() {
        val choices = ScheduleInventory(0, LocalSchedules(), null).describe(term).choices
        assertEquals(listOf(null, "新建", "导入", "导入"), choices.map { it.setup })
        assertTrue(choices.none { it.canRemove || it.canReplace || it.unavailable != null })
        for (origin in listOf(ScheduleOrigin.MANUAL, ScheduleOrigin.ICS, ScheduleOrigin.TABLE)) {
            assertThrows(IllegalArgumentException::class.java) {
                providers.apply(LocalSchedules(), SourceEdit.Select(origin))
            }
        }
        for (edit in listOf(
            SourceEdit.Remove(ScheduleOrigin.SCHOOL), SourceEdit.Remove(ScheduleOrigin.ICS),
            SourceEdit.CreateManual(semester), SourceEdit.Import(semester, emptyList()),
        )) {
            assertThrows(IllegalArgumentException::class.java) { providers.apply(imported, edit) }
        }
    }

    @Test fun tableRequiresExplicitRemovalAndNeverOverwritesIcsOrManual() {
        val edit = SourceEdit.ImportTable(semester, listOf(lesson.copy(name = "CSV")))
        val selected = providers.apply(imported, edit)
        assertEquals(listOf(ScheduleOrigin.TABLE), selected.order)
        assertEquals("CSV", LocalSnapshot(9, selected).result!!.schedule.courseNames().single())
        assertThrows(IllegalArgumentException::class.java) {
            providers.apply(selected, SourceEdit.Remove(ScheduleOrigin.TABLE))
        }
        val inactive = providers.apply(selected, SourceEdit.Select(ScheduleOrigin.ICS))
        val view = ScheduleInventory(9, inactive, null).describe(term)
        val choice = view.choices.single { it.origin == ScheduleOrigin.TABLE }
        assertTrue(choice.canRemove)
        assertFalse(choice.canReplace)
        assertThrows(IllegalArgumentException::class.java) { providers.apply(inactive, edit) }
        assertEquals(imported, providers.apply(inactive, SourceEdit.Remove(ScheduleOrigin.TABLE)))
        val limited = ScheduleProviders(ScheduleProvider.Ics.registration(), ScheduleProvider.School.registration())
        assertThrows(UnavailableScheduleProvider::class.java) { limited.apply(imported, edit) }
    }

    @Test fun blockedOrMissingStoredSourceNeverFallsBackToSchoolOrClearsTheOldData() {
        val school = ScheduleProvider.School.registration()
        for (limited in listOf(
            ScheduleProviders(school, ScheduleProvider.Ics.registration("暂停导入")), ScheduleProviders(school),
        )) {
            val view = ScheduleInventory(4, imported, null, limited).describe(term)
            val old = view.choices.single { it.origin == view.active }
            assertNotNull(old.unavailable)
            assertFalse(old.canReplace)
            assertThrows(UnavailableScheduleProvider::class.java) {
                LocalSnapshot(4, imported, providers = limited).result
            }
            for (edit in listOf(SourceEdit.Select(ScheduleOrigin.ICS), SourceEdit.Import(semester, listOf(lesson)))) {
                assertThrows(UnavailableScheduleProvider::class.java) { limited.apply(imported, edit) }
            }
            val restored = limited.apply(imported, SourceEdit.Select(ScheduleOrigin.SCHOOL))
            assertEquals(imported, providers.apply(restored, SourceEdit.Select(ScheduleOrigin.ICS)))
        }
    }

    @Test fun disabledOnlineSourceDoesNotMakeTheFirstLocalSourceTheDefault() {
        val limited = ScheduleProviders(
            ScheduleProvider.Manual.registration(), ScheduleProvider.School.registration("教务维护中"),
        )
        val view = ScheduleInventory(0, LocalSchedules(), null, limited).describe(term)
        assertEquals(ScheduleOrigin.SCHOOL, view.active)
        assertEquals("教务维护中", view.choices.last().unavailable)
        assertThrows(UnavailableScheduleProvider::class.java) { limited.resolve(LocalSchedules()) }
        assertEquals(manual, limited.apply(LocalSchedules(), SourceEdit.CreateManual(semester)))
    }

    @Test fun schoolSummaryIncludesTheLastActualTeachingWeek() {
        val subject = ScheduleIndex.Builder(semester).apply {
            add(semester.mondayOf(19).toString(), 19, "课程设计", "", "10:00", "11:00")
        }.build()
        val view = ScheduleInventory(0, LocalSchedules(), subject).describe(term)
        assertEquals(19, view.choices.single { it.origin == view.active }.semester?.teachingWeeks)
        assertEquals(1, view.schoolCount)
    }
}
