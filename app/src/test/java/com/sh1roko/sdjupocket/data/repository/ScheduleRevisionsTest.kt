package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import org.junit.Assert.*
import org.junit.Test

class ScheduleRevisionsTest {
    @Test fun emptyHistoriesDoNotAllowAnOldRequestToJoinANewVisit() {
        val first = ScheduleRevisions.start()
        val other = ScheduleRevisions.start()
        val term = AcademicTerm(2026, 2)
        val issued = ScheduleRevisions.Issued(first)
        assertTrue(issued.current(first, term))
        assertFalse(issued.current(other, term))
        assertFalse(issued.current(other.record(setOf("2025-2026-2")), term))
    }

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
        assertTrue(detail.pending(first, fall))
        // A first read cancelled by a term switch must still be retried from disk.
        assertTrue(detail.pending(first, fall))
        detail.markShown(first, fall)
        assertFalse(detail.pending(first, fall))
        assertFalse(detail.pending(first, spring))
        assertTrue(overview.pending(first, fall))
        val secondWindow = ScheduleRevisions.RestoredTerms()
        assertTrue(secondWindow.pending(first, fall))
        secondWindow.markShown(first, fall)
        assertFalse(secondWindow.pending(first, fall))
        val other = first.record(setOf(spring.key), restored = true)
        assertFalse(detail.pending(other, fall))
        assertTrue(detail.pending(other, spring))
        assertTrue(detail.pending(other.record(setOf(fall.key), restored = true), fall))
        assertFalse(detail.pending(other.record(setOf(fall.key)), fall))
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
