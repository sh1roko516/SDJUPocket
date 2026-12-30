package com.sh1roko.sdjupocket.dev

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReminderEventsTest {
    @get:Rule val dir = TemporaryFolder()
    private val now = 1_800_000_000_000L
    private fun event(minutes: Int, id: String = "lesson") = ReminderEvent(id, now + minutes * 60_000L, "课程", null)

    @Test fun validateShapeClockWindowAndDimensions() {
        fun record(id: String = "local.1", at: Long = now + 1, extra: String = "") =
            """{"id":"$id","at":$at,"title":"课程"$extra}"""
        fun parse(rows: String) = parseReminders("""{"events":[$rows]}""", now)
        val last = now + 86_400_000L
        assertEquals(listOf(now + 1, last), parse(record("second", last) + "," + record()).map { it.at })
        assertTrue(parse("").isEmpty())
        for (bad in listOf(
            record(at = now), record(at = last + 1), record(""), record("含空格 "), record("a".repeat(73)),
            record() + "," + record(), record(extra = ""","detail":" 文字""""), record(extra = ""","url":"test""""),
            (0..10).joinToString(",") { record(it.toString()) },
        )) assertThrows(IllegalArgumentException::class.java) { parse(bad) }
        assertThrows(IllegalArgumentException::class.java) { parse(" ".repeat(4096)) }
    }

    @Test fun beforeStartOnlyDeduplicatesAfterReentryAndChangingLead() {
        val first = event(10)
        val second = event(10, "b")
        val later = event(30, "c")
        val items = listOf(event(-2), event(0), first, second, later)
        val plan = planReminders(items, 10, now, emptyMap())
        assertEquals(listOf(first, second), plan.due)
        assertEquals(now + 20 * 60_000L, plan.next)
        val reopened = planReminders(items, 15, now + 2_000, plan.sent)
        assertTrue(reopened.due.isEmpty())
        assertEquals(now + 15 * 60_000L, reopened.next)
        val after = planReminders(items, 10, now + 29 * 60_000L, reopened.sent)
        assertEquals(listOf(later), after.due)
        assertEquals(setOf(later.key), after.sent.keys)
        assertTrue(planReminders(items, 10, later.at, emptyMap()).due.isEmpty())
    }

    @Test fun invalidGrantsFailClosedAndTruncatedReceiptsAreIsolatedBySubscription() {
        val store = SurfaceStore(dir.root)
        val first = SurfaceGrant("1".repeat(64), "2".repeat(64), 10)
        val other = first.copy(owner = "3".repeat(64), ticket = java.util.UUID.randomUUID().toString())
        val pair = SurfaceBindings(reminders = listOf(first, other).associateBy { it.owner })
        store.save(pair)
        assertEquals(pair, store.read())
        File(dir.root, "surfaces-v1").writeBytes(byteArrayOf(1))
        assertTrue(store.read().empty)
        val receipts = ReminderReceipts(dir.root)
        val sent = planReminders(listOf(event(1)), 5, now, emptyMap()).sent
        receipts.save(first, sent)
        receipts.save(other, sent)
        val record = File(dir.root, "sent-" + first.ticket)
        assertFalse(record.readText().contains("lesson"))
        record.writeBytes(byteArrayOf(2))
        assertTrue(receipts.read(first).isEmpty())
        assertEquals(sent, ReminderReceipts(dir.root).read(other))
        receipts.prune(SurfaceBindings(reminders = mapOf(other.owner to other)))
        assertFalse(record.exists())
        assertEquals(sent, receipts.read(other))
    }
}
