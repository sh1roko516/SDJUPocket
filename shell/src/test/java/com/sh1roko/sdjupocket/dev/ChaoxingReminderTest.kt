package com.sh1roko.sdjupocket.dev

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChaoxingReminderTest {
    @get:Rule val dir = TemporaryFolder()
    private val now = 1_746_000_000_000L
    private val day = 86_400_000L
    private val login = "synthetic-login"
    private val first = ChaoxingDeadline("a".repeat(64), now + 10_000)
    private val scope = ChaoxingReminderScope(login.encodeToByteArray().sha256(), "c".repeat(64), "d".repeat(64))
    private val enabled = ChaoxingReminderState(scope.owner, scope)

    private fun example(id: String) = File(System.getProperty("shell.examples"), "examples/$id.sdplugin")
        .inputStream().use(Preview::read)

    private fun feed(
        vararg items: ChaoxingDeadline, at: Long? = now, key: String = login, paused: Boolean = false,
    ) = LearningFeed(key, false, at, false, paused = paused, reminders = items.toList()) { _, _, _, _, _ ->
        error("Reminder evaluation cannot request a page")
    }

    @Test fun strictFutureWindowSchedulesEarliestEligibleInstantOnly() {
        val later = ChaoxingDeadline(first.key, now + day + 100)
        val exactly = ChaoxingDeadline(first.key, now + day)
        val feed = feed(later, exactly, ChaoxingDeadline(first.key, now), ChaoxingDeadline("", now + 1),
            ChaoxingDeadline("task", now + 2), ChaoxingDeadline(first.key, Long.MAX_VALUE))
        val waiting = enabled.evaluate(feed, now)
        assertFalse(waiting.post)
        assertEquals(now + 1, waiting.nextAt)
        val entered = waiting.state.evaluate(feed, now + 1)
        assertTrue(entered.post)
        assertEquals(1, entered.state.sent.size)
        assertEquals(now + 101, entered.nextAt)
        val delayed = entered.state.evaluate(feed, now + 200)
        assertTrue(delayed.post)
        assertEquals(2, delayed.state.sent.size)
        assertNull(delayed.nextAt)
        assertEquals(now + day, delayed.state.until)
    }

    @Test fun noAlarmForStaleFutureMissingOrPausedSnapshotAndNoDeliveryAtExpiry() {
        val due = ChaoxingDeadline(first.key, now + day + 1)
        assertNull(chaoxingReminderPlan(feed(ChaoxingDeadline(first.key, now + day * 2 - 1)), now).nextAt)
        for (stale in listOf(feed(first, at = null), feed(first, at = now + 1), feed(first, paused = true),
                feed(first, at = now - day), feed(due, at = now - day))) {
            assertEquals(ChaoxingReminderPlan(), chaoxingReminderPlan(stale, now))
        }
        assertFalse(enabled.evaluate(feed(first), first.deadline).post)
        assertFalse(enabled.evaluate(feed(due), now + day).post)
        assertTrue(enabled.evaluate(feed(due), now + day - 1).post)
    }

    @Test fun oneReceiptPerStableIdAndDeadlineSurvivesRestartAndClockRollback() {
        val store = ChaoxingReminderStore(dir.root)
        val other = ChaoxingDeadline("b".repeat(64), first.deadline)
        val items = feed(first, first, other)
        val result = enabled.evaluate(items, now)
        assertTrue(result.post)
        assertEquals(2, result.state.sent.size)
        store.save(result.state)
        val reopened = requireNotNull(ChaoxingReminderStore(dir.root).read())
        assertEquals(result.state, reopened)
        assertFalse(reopened.evaluate(items, now + 1).post)
        assertFalse(reopened.evaluate(feed(), now + 1).state.accepts(reopened.tap, now + 2))
        assertTrue(reopened.evaluate(feed(ChaoxingDeadline(first.key, first.deadline + 1)), now + 1).post)
        val expired = reopened.evaluate(items, first.deadline)
        val rollback = expired.state.evaluate(items, now)
        assertFalse(rollback.post)
        assertEquals(first.deadline, rollback.nextAt)
        assertThrows(IllegalArgumentException::class.java) { reopened.evaluate(feed(first, key = "another"), now) }
        val raw = dir.root.listFiles()!!.single().readBytes().decodeToString()
        assertFalse(raw.contains(login))
        assertFalse(raw.contains(first.key))
    }

    @Test fun onlyLiveSingleUseTapAndMatchingGrantsSurvive() {
        val store = ChaoxingReminderStore(dir.root)
        val sent = enabled.evaluate(feed(first), now).state
        assertFalse(sent.accepts(null, now))
        assertFalse(sent.accepts("fake", now))
        assertTrue(sent.accepts(sent.tap, now))
        assertTrue(sent.accepts(sent.tap, now, feed(first)))
        assertFalse(sent.accepts(sent.tap, now, feed(first, paused = true)))
        assertFalse(sent.accepts(sent.tap, now, feed(first, key = "another")))
        assertFalse(sent.accepts(sent.tap, now, feed(first, at = now - day)))
        assertFalse(sent.accepts(sent.tap, now, feed()))
        assertFalse(sent.accepts(sent.tap, first.deadline))
        assertFalse(sent.copy(tap = "", until = 0).accepts(sent.tap, now))
        for (digest in listOf(scope.source, scope.reader)) {
            store.save(sent)
            store.forget("e".repeat(64))
            assertEquals(sent, store.read())
            LearningGrants(dir.root).forget(digest)
            val disabled = requireNotNull(store.read())
            assertNull(disabled.scope)
            assertFalse(disabled.accepts(sent.tap, now))
            assertFalse(disabled.copy(scope = scope).evaluate(feed(first), now + 1).post)
        }
        store.clear()
        assertNull(store.read())
    }

    @Test fun changingEitherPackageLoginOrGrantInvalidatesNotificationDestination() {
        val reader = example("page.chaoxing").entry
        val source = example("adapter.chaoxing").entry
        fun inventory(
            page: Entry = reader, adapter: Entry = source, session: String? = login,
            grants: Set<String> = setOf(page.digest, adapter.digest), paused: Boolean = false,
        ) = Inventory(
            listOf(page, adapter), emptyList(), mapOf(page.digest to PluginConfig(
                bindings = mapOf(CHAOXING_RECORDS to listOf(SourceRef(adapter.spec.id, adapter.digest))))),
            learning = LearningAccess(session, approvals = grants, paused = paused),
        )
        val authorized = inventory()
        val binding = requireNotNull(authorized.chaoxingReminderScope(reader))
        assertNull(authorized.chaoxingReminderScope(source))
        val state = ChaoxingReminderState(binding.owner, binding)
        assertEquals(reader, state.destination(authorized))
        assertNull(state.destination(inventory(page = reader.copy(enabled = false))))
        assertNull(state.destination(inventory(adapter = source.copy(enabled = false))))
        assertNull(state.destination(inventory(page = reader.copy(digest = scope.reader))))
        assertNull(state.destination(inventory(adapter = source.copy(digest = scope.source))))
        assertNull(state.destination(inventory(session = "changed")))
        assertNull(state.destination(inventory(session = null)))
        assertNull(state.destination(inventory(paused = true)))
        assertNull(state.destination(inventory(grants = setOf(reader.digest))))
        assertNull(state.destination(inventory(grants = setOf(source.digest))))
    }

    @Test fun regrantNeverReactivatesAndLogoutErasesReceipts() {
        val connection = object : LearningConnection {
            var loggedIn = true
            override fun current() = if (loggedIn) feed(first) else null
            override suspend fun prepare(submission: LearningSubmission?): () -> Unit = error("No network")
            override fun clear() { loggedIn = false }
        }
        val shelf = ExtensionShelf(dir.root, learning = connection)
        val source = example("adapter.chaoxing").also { shelf.install(it) }.entry
        val reader = example("page.chaoxing").also { shelf.install(it) }.entry
        val selected = shelf.select(reader, CHAOXING_RECORDS, source)
        val granted = shelf.allowLearning(source, true, selected.revision)
        val ready = shelf.allowLearning(reader, true, granted.revision)
        val binding = requireNotNull(ready.chaoxingReminderScope(reader))
        val feed = requireNotNull(shelf.snapshot(reader).learning)
        val store = ChaoxingReminderStore(dir.root)
        store.save(ChaoxingReminderState(binding.owner, binding).evaluate(feed, now).state)
        val revoked = shelf.allowLearning(source, false, ready.revision)
        val regranted = shelf.allowLearning(source, true, revoked.revision)
        assertTrue(regranted.canReadLearning(reader))
        assertNull(requireNotNull(store.read()).scope)
        shelf.signOutLearning(regranted.revision)
        assertNull(store.read())
    }
}
