package com.sh1roko.sdjupocket.contracts.study

import java.time.Instant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudyModelsTest {
    private val deadline = Instant.parse("2026-08-12T01:00:00Z")
    private val item = StudyAssignment("private-title", "private-course", "private-id", deadline, false, "private-key")

    @Test fun onlyPendingAssignmentsUnder24HoursAreUrgent() {
        assertFalse(item.isUrgent(deadline.minusSeconds(86_400)))
        assertTrue(item.isUrgent(deadline.minusSeconds(86_399)))
        assertFalse(item.isDue(deadline))
        assertFalse(item.isUrgent(deadline))
    }

    @Test fun defaultFormattingDoesNotDiscloseDetails() {
        val exam = StudyExam(item.title, item.course, "private-time", "private-status")
        assertFalse(listOf(item, exam).toString().contains("private-"))
    }
}
