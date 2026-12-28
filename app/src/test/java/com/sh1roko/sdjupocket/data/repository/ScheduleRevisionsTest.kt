package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import org.junit.Assert.*
import org.junit.Test

class ScheduleRevisionsTest {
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
