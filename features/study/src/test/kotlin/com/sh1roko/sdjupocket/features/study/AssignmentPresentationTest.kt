package com.sh1roko.sdjupocket.features.study

import com.sh1roko.sdjupocket.contracts.study.StudyAssignment
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class AssignmentPresentationTest {
    private val now = Instant.EPOCH
    private fun item(title: String, seconds: Long, course: String = "A") =
        StudyAssignment(title, course, null, now.plusSeconds(seconds), false)

    @Test fun previewCountsBeyondItsLimitInOnePassAndKeepsEarlierTies() {
        val first = item("第三题", 60)
        val second = item("第二题", 60)
        val soonest = item("报告", 1)
        val source = sequenceOf(
            item("过期", -1), item("刚截止", 0), item("明天", 86_400),
            first, second, item("第一题", 60), soonest, item("同样时间", 60),
        ).constrainOnce().asIterable()
        val summary = assignmentSummary(source, now, limit = 3)
        assertEquals(6, summary.pendingCount)
        assertEquals(5, summary.urgentCount)
        assertEquals(listOf(soonest, first, second), summary.nearest)
    }

    @Test fun singlePreviewReevaluatesBothBoundariesAndClockRollback() {
        val tomorrow = item("期末", 86_400)
        val source = listOf(tomorrow, tomorrow.copy(title = "下一项"))
        assertSame(tomorrow, assignmentSummary(source, now).nearest.single())
        assertEquals(0, assignmentSummary(source, now).urgentCount)
        assertEquals(2, assignmentSummary(source, now.plusNanos(1)).urgentCount)
        val expired = assignmentSummary(source, tomorrow.deadline)
        assertEquals(0, expired.pendingCount)
        assertEquals(emptyList<StudyAssignment>(), expired.nearest)
        assertEquals(2, assignmentSummary(source, now).pendingCount)
        assertThrows(IllegalArgumentException::class.java) { assignmentSummary(source, now, limit = 2) }
    }

    @Test fun rowsKeepUniqueKeysForDuplicatesAndHashCollisionsAcrossTimeAndSorting() {
        val a = item("Aa", 10, "B")
        val b = a.copy(title = "BB")
        assertEquals(a.hashCode(), b.hashCode())
        val c = item("最后", 20)
        val source = listOf(b, c, a, b)
        val urgent = AssignmentRows(source, AssignmentOrder.Urgency)
        val course = AssignmentRows(source, AssignmentOrder.Course)
        val start = urgent.at(now)
        assertEquals(listOf(a, b, b, c), start.map { it.value })
        assertEquals(source.size, start.map { it.key }.distinct().size)
        assertEquals(listOf(c, a, b, b), course.at(now).map { it.value })
        assertEquals(start.takeLast(1).map { it.key } + start.dropLast(1).map { it.key }, course.at(now).map { it.key })
        for (rows in listOf(urgent, course)) {
            val initial = rows.at(now)
            assertSame(initial, rows.at(a.deadline.minusNanos(1)))
            val pending = rows.at(a.deadline)
            assertEquals(c, pending.single().value)
            assertSame(pending, rows.at(c.deadline.minusNanos(1)))
            assertEquals(emptyList<AssignmentRow>(), rows.at(c.deadline))
            assertEquals(initial, rows.at(now))
        }
    }
}
