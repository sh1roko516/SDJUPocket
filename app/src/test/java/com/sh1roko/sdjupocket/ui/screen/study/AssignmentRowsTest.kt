package com.sh1roko.sdjupocket.ui.screen.study

import androidx.compose.runtime.mutableStateOf
import com.sh1roko.sdjupocket.data.remote.study.StudyAssignment
import com.sh1roko.sdjupocket.ui.viewmodel.StudyUiState
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Test

class AssignmentRowsTest {
    private val now = Instant.EPOCH
    private val first = StudyAssignment("报告", "B", null, now.plusSeconds(60), false)
    private val second = StudyAssignment("练习", "A", null, now.plusSeconds(120), false)

    @Test fun deadlineWindowsHandleClockRollbackTiesAndJumpsInBothOrders() {
        for (order in AssignmentOrder.entries) {
            val clock = mutableStateOf(now)
            val rows = assignmentRows(listOf(second, first, first), order, clock)
            val initial = rows.value
            clock.value = second.deadline
            assertEquals(emptyList<AssignmentRow>(), rows.value)
            clock.value = first.deadline
            val pending = rows.value
            assertEquals(second, pending.single().value)
            clock.value = second.deadline.minusNanos(1)
            assertSame(pending, rows.value)
            clock.value = first.deadline.minusNanos(1)
            assertEquals(initial, rows.value)
            clock.value = now.minusSeconds(1)
            assertEquals(initial, rows.value)
        }
    }

    @Test fun ticksKeepTheListUntilADeadlineAndLeaveTheOtherKeysAlone() {
        val clock = mutableStateOf(now)
        val source = listOf(first, second, second)
        val overview = StudyUiState(assignments = source)
        val rows = assignmentRows(source, AssignmentOrder.Urgency, clock)
        val initial = rows.value
        assertEquals(3, initial.map { it.key }.distinct().size)
        clock.value = now.plusSeconds(30)
        assertSame(initial, rows.value)
        clock.value = first.deadline
        assertEquals(initial.drop(1), rows.value)
        assertEquals(overview.pendingAssignments(clock.value), rows.value.map { it.value })
        clock.value = second.deadline
        assertEquals(emptyList<AssignmentRow>(), rows.value)
    }

    @Test fun keysFollowAssignmentsAcrossSortsAndSameLengthReplacements() {
        val clock = mutableStateOf(now)
        val source = listOf(first, second)
        val initial = assignmentRows(source, AssignmentOrder.Urgency, clock).value.map { it.key }
        val byCourse = assignmentRows(source, AssignmentOrder.Course, clock).value
        assertEquals(initial.reversed(), byCourse.map { it.key })
        val reordered = assignmentRows(source.reversed(), AssignmentOrder.Urgency, clock).value
        assertEquals(initial, reordered.map { it.key })
        val replacement = first.copy(title = "新报告")
        val refreshed = assignmentRows(listOf(replacement, second), AssignmentOrder.Urgency, clock).value
        assertNotEquals(initial.first(), refreshed.first().key)
        assertEquals(initial.last(), refreshed.last().key)
        assertEquals(replacement, refreshed.first().value)
    }
}
