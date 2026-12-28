package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import org.junit.Assert.*
import org.junit.Test

class ScheduleRevisionsTest {
    @Test fun waitingForIoOrTheCommitGateDoesNotRetargetARefresh() {
        val first = AcademicTerm(2026, 1)
        val other = AcademicTerm(2026, 2)
        val initial = ScheduleRevisions.Empty
        val request = ScheduleRevisions.Issued(initial)
        val unrelated = initial.record(setOf(other.key))
        val replaced = unrelated.record(setOf(first.key), restored = true)
        val back = replaced.record(setOf(first.key))
        assertTrue(request.current(unrelated, first))
        assertFalse(request.current(replaced, first))
        assertFalse(request.current(back, first))
        assertTrue(ScheduleRevisions.Issued(back).current(back, first))
    }

    @Test fun firstViewIsIsolatedByWindowPageTermAndRestoreGeneration() {
        val fall = AcademicTerm(2026, 1)
        val spring = AcademicTerm(2026, 2)
        val detail = ScheduleRevisions.RestoredTerms()
        val overview = ScheduleRevisions.RestoredTerms()
        val first = ScheduleRevisions.Empty.record(setOf(fall.key), restored = true)
        assertTrue(detail.firstView(first, fall))
        assertFalse(detail.firstView(first, fall))
        assertFalse(detail.firstView(first, spring))
        assertTrue(overview.firstView(first, fall))
        val secondWindow = ScheduleRevisions.RestoredTerms()
        assertTrue(secondWindow.firstView(first, fall))
        assertFalse(secondWindow.firstView(first, fall))
        val other = first.record(setOf(spring.key), restored = true)
        assertFalse(detail.firstView(other, fall))
        assertTrue(detail.firstView(other, spring))
        assertTrue(detail.firstView(other.record(setOf(fall.key), restored = true), fall))
        assertFalse(detail.firstView(other.record(setOf(fall.key)), fall))
    }

    @Test fun rapidChangesCannotHideAnotherTermsRestoreOrMutateEarlierSnapshots() {
        val fall = AcademicTerm(2026, 1)
        val spring = AcademicTerm(2026, 2)
        val empty = ScheduleRevisions.Empty
        val restored = empty.record(setOf(fall.key, spring.key), restored = true)
        val changed = restored.record(setOf(spring.key))
        assertNull(empty[fall])
        assertSame(restored[fall], changed[fall])
        assertTrue(changed[fall]!!.restored)
        assertNotSame(restored[spring], changed[spring])
        assertFalse(changed[spring]!!.restored)
        assertTrue(restored[spring]!!.restored)
    }
}
