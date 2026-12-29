package com.sh1roko.sdjupocket

import com.sh1roko.sdjupocket.automation.ReminderKind
import com.sh1roko.sdjupocket.widget.WidgetKind
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PendingEntryTest {
    private val sunday = LocalDate.of(2025, 8, 31)
    private val monday = sunday.plusDays(1)

    @Test fun widgetKeepsItsMondayAcrossUnlockRotationAndTermChange() {
        val target = widgetEntryTarget(WidgetKind.Next.name, monday.toString(), sunday)
        val original = requireNotNull(PendingEntry.received(target, sunday))
        assertEquals(monday, scheduleEntryDate(original.target, original.date, sunday))
        val restored = requireNotNull(PendingEntry.restored(original.target.name, original.date.toString()))
        assertEquals(original, restored)
        assertEquals(monday, scheduleEntryDate(restored.target, restored.date, monday))
        val later = monday.plusDays(2)
        assertEquals(later, scheduleEntryDate(restored.target, restored.date, later))
    }

    @Test fun reminderUsesShanghaiMidnightAndKeepsTheOriginalDateWhenConsumedLater() {
        val midnight = Instant.parse("2025-08-31T16:00:00Z").toEpochMilli()
        fun course(at: Long) = reminderEntryTarget(ReminderKind.COURSE.name, at, sunday)
        assertEquals(EntryTarget.Schedule, course(midnight - 1))
        val pending = requireNotNull(PendingEntry.received(course(midnight), sunday))
        assertEquals(EntryTarget.Tomorrow, pending.target)
        assertEquals(monday, pending.date)
        assertEquals(monday, scheduleEntryDate(pending.target, pending.date, monday))
        assertEquals(EntryTarget.Schedule, course(midnight + 86_400_000L))
        assertEquals(EntryTarget.Schedule, course(0))
    }

    @Test fun midnightReminderUsesTheSelectedCampusAtTapTime() {
        val at = Instant.parse("2025-08-31T15:30:00Z").toEpochMilli()
        fun course(zone: String) = reminderEntryTarget(ReminderKind.COURSE.name, at, sunday, ZoneId.of(zone))
        assertEquals(EntryTarget.Tomorrow, course("Asia/Tokyo"))
        assertEquals(EntryTarget.Schedule, course("Asia/Shanghai"))
    }

    @Test fun invalidFutureAndExpiredWidgetDatesStayOnToday() {
        for (date in listOf(null, "invalid", "2025-08-30", "2025-09-02")) {
            val target = widgetEntryTarget(WidgetKind.Next.name, date, sunday)
            val pending = requireNotNull(PendingEntry.received(target, sunday))
            assertEquals(sunday, pending.date)
            assertEquals(monday, scheduleEntryDate(pending.target, pending.date, monday))
        }
        assertEquals(sunday, scheduleEntryDate(EntryTarget.Tomorrow, monday.plusDays(1), sunday))
        assertEquals(sunday, scheduleEntryDate(EntryTarget.Schedule, null, sunday))
        assertEquals(monday, scheduleEntryDate(EntryTarget.Tomorrow, null, sunday))
    }

    @Test fun unrelatedAndConsumedEntriesNeverRestoreACourseDate() {
        for ((kind, target) in listOf(
            ReminderKind.HOMEWORK to EntryTarget.Homework,
            ReminderKind.ELECTRICITY to EntryTarget.Power,
        )) {
            val pending = requireNotNull(PendingEntry.received(reminderEntryTarget(kind.name, 0, sunday), sunday))
            assertEquals(target, pending.target)
            assertNull(pending.date)
            assertEquals(pending, PendingEntry.restored(target.name, null))
        }
        assertNull(PendingEntry.received(reminderEntryTarget("unknown", 0, sunday), sunday))
        assertNull(PendingEntry.restored(null, null))
        assertNull(PendingEntry.restored("unknown", monday.toString()))
        assertNull(PendingEntry.restored(EntryTarget.Tomorrow.name, null))
        assertNull(PendingEntry.restored(EntryTarget.Schedule.name, "invalid"))
    }
}
