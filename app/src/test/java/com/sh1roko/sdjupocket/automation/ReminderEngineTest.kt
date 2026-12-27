package com.sh1roko.sdjupocket.automation

import com.sh1roko.sdjupocket.automation.ReminderKind.COURSE
import com.sh1roko.sdjupocket.automation.ReminderKind.ELECTRICITY
import com.sh1roko.sdjupocket.automation.ReminderKind.HOMEWORK
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ReminderEngineTest {
    private val minute = 60_000L
    private val day = 24 * 60 * minute
    private fun time(value: String, zone: ZoneId = ReminderEngine.DEFAULT_ZONE) =
        LocalDateTime.parse(value).atZone(zone).toInstant().toEpochMilli()

    private val now = time("2026-12-19T11:00")
    private val enabled = ReminderRule(enabled = true)
    private val all = ReminderSettings(rules = ReminderKind.entries.associateWith { enabled })
    private val actions = mutableListOf<ReminderAction>()
    private val sent: (ReminderAction) -> Boolean = { actions.add(it) }
    private fun ReminderResult.reason(kind: ReminderKind) = records.getValue(kind).reason

    @Test fun courseWindowIncludesFifteenMinutesAndHomeworkExcludesExactlyOneDay() {
        val inputs = ReminderInputs(
            courses = listOf(ReminderItem("class", now + 15 * minute)),
            homework = listOf(ReminderItem("task", now + day)),
        )
        val before = ReminderEngine.evaluate("A", ReminderState(all), inputs, now - 1, deliver = sent)
        assertEquals(now, before.nextAt)
        val onTime = ReminderEngine.evaluate("A", before.state, inputs, now, deliver = sent)
        assertEquals(COURSE, actions.single().kind)
        assertEquals(now + 1, onTime.nextAt)
        val later = ReminderEngine.evaluate("A", onTime.state, inputs, now + 1, deliver = sent)
        assertEquals(listOf(COURSE, HOMEWORK), actions.map { it.kind })
        assertEquals(ReminderReason.DUPLICATE, later.reason(COURSE))
        assertNull(later.nextAt)
    }

    @Test fun deduplicationUsesOccurrenceAndAccountAndRechecksTheCurrentList() {
        val first = ReminderItem("course-private-id", now + 10 * minute)
        val hidden = ReminderItem("hidden", now + 1, eligible = false)
        val inputs = ReminderInputs(
            courses = listOf(hidden, first, first, ReminderItem(" ", now + 1)),
            homework = listOf(ReminderItem("done", now + 1, false), ReminderItem("expired", now)),
        )
        val result = ReminderEngine.evaluate("A", ReminderState(all), inputs, now, deliver = sent)
        val action = actions.single()
        assertEquals(first, action.item)
        assertEquals(1, action.event.schemaVersion)
        assertEquals("official.schedule", action.event.source)
        assertEquals(now - 5 * minute, action.event.occurredAt)
        assertFalse(first.id in action.event.toString())
        assertEquals(ReminderReason.EXPIRED, result.reason(HOMEWORK))
        val removed = ReminderEngine.evaluate("A", result.state, ReminderInputs(courses = listOf(hidden)), now, deliver = sent)
        assertEquals(ReminderReason.EMPTY, removed.reason(COURSE))
        assertEquals(ReminderReason.UNAVAILABLE, removed.reason(HOMEWORK))
        val moved = inputs.copy(courses = listOf(first.copy(at = first.at + minute)))
        ReminderEngine.evaluate("A", removed.state, moved, now, deliver = sent)
        ReminderEngine.evaluate("B", ReminderState(all), inputs, now, deliver = sent)
        assertEquals(3, actions.map { it.token }.toSet().size)
        assertEquals(action.event.correlationId, actions[1].event.correlationId)
        assertNotEquals(action.event.ownerScope, actions[2].event.ownerScope)
    }

    @Test fun previewAppliesQuotaWithoutCallingTheHostOrAdvancingTheClock() {
        val settings = all.withRule(HOMEWORK, enabled.copy(dailyLimit = 1))
        val state = ReminderState(settings)
        val tasks = listOf(ReminderItem("later", now + 2 * minute), ReminderItem("first", now + minute))
        val inputs = ReminderInputs(homework = tasks, power = PowerReading(30.0, now, "room"))
        val result = ReminderEngine.evaluate("A", state, inputs, now, preview = true, deliver = sent)
        assertSame(state, result.state)
        assertEquals(ReminderReason.PREVIEW, result.reason(HOMEWORK))
        assertEquals(1, result.records.getValue(HOMEWORK).count)
        assertTrue(actions.isEmpty())
        val actual = ReminderEngine.evaluate("A", state, inputs, now, deliver = sent)
        assertEquals("first", actions.single().item?.id)
        assertEquals(ReminderReason.SENT, actual.reason(HOMEWORK))
    }

    @Test fun lateOrUnauthorizedWorkCannotRunAndAChangedDeadlineIsANewOccurrence() {
        val inputs = ReminderInputs(homework = listOf(ReminderItem("task", now + minute)))
        val blocked = ReminderEngine.evaluate("A", ReminderState(all), inputs, now, notificationsAllowed = false, deliver = sent)
        assertEquals(ReminderReason.PERMISSION, blocked.reason(HOMEWORK))
        assertTrue(blocked.state.deliveries.isEmpty())
        val expired = ReminderEngine.evaluate("A", blocked.state, inputs, now + minute, deliver = sent)
        assertEquals(ReminderReason.EXPIRED, expired.reason(HOMEWORK))
        assertTrue(actions.isEmpty())
        for (offset in listOf(2, 2, 3)) {
            val moved = ReminderInputs(homework = List(2) { ReminderItem("task", now + offset * minute) })
            ReminderEngine.evaluate("A", expired.state, moved, now + minute, deliver = sent)
        }
        // Replaying the same state after a crash replaces the same notification.
        assertEquals(actions[0].token, actions[1].token)
        assertNotEquals(actions[1].token, actions[2].token)
    }

    @Test fun pauseDisableAccountChangeAndClockRollbackBlockDelivery() {
        val inputs = ReminderInputs(courses = listOf(ReminderItem("x", now + 1)))
        val original = ReminderEngine.evaluate("A", ReminderState(all), ReminderInputs(), now).state
        val other = ReminderEngine.evaluate("B", original, inputs, now, deliver = sent)
        assertEquals(ReminderReason.OWNER_CHANGED, other.reason(COURSE))
        assertSame(original, other.state)
        val rollback = ReminderEngine.evaluate("A", original, inputs, now - 100, deliver = sent)
        assertEquals(ReminderReason.CLOCK_ROLLBACK, rollback.reason(COURSE))
        assertSame(original, rollback.state)
        assertEquals(now, rollback.nextAt)
        for (settings in listOf(all.copy(paused = true), ReminderSettings())) {
            val result = ReminderEngine.evaluate("A", original.copy(settings = settings), inputs, now, deliver = sent)
            assertEquals(if (settings.paused) ReminderReason.PAUSED else ReminderReason.DISABLED, result.reason(COURSE))
            assertNull(result.nextAt)
        }
        assertTrue(actions.isEmpty())
    }

    @Test fun quietHoursSkipExpiredCoursesAndRecheckUnsubmittedWorkAtTheEnd() {
        val quiet = enabled.copy(quietStart = 22 * 60, quietEnd = 7 * 60)
        val settings = all.withRule(COURSE, quiet).withRule(HOMEWORK, quiet)
        val night = time("2026-12-19T22:00")
        val morning = time("2026-12-20T07:00")
        val inputs = ReminderInputs(
            courses = listOf(ReminderItem("class", night + minute)),
            homework = listOf(ReminderItem("task", morning + minute)),
        )
        val result = ReminderEngine.evaluate("A", ReminderState(settings), inputs, night, deliver = sent)
        assertEquals(ReminderReason.QUIET, result.reason(COURSE))
        assertNull(result.records[COURSE]?.nextAt)
        assertEquals(morning, result.nextAt)
        val early = ReminderEngine.evaluate("A", result.state, inputs, morning - 1, deliver = sent)
        assertEquals(morning, early.nextAt)
        val completed = inputs.copy(homework = emptyList())
        val done = ReminderEngine.evaluate("A", early.state, completed, morning, deliver = sent)
        assertEquals(ReminderReason.EMPTY, done.reason(HOMEWORK))
        assertTrue(actions.isEmpty())
    }

    @Test fun quotaIsPerRuleAndResetsAtLocalMidnight() {
        val midnight = time("2026-12-20T00:00")
        val settings = all.withRule(COURSE, enabled.copy(dailyLimit = 1))
        val inputs = ReminderInputs(
            courses = listOf(ReminderItem("first", midnight), ReminderItem("next", midnight + minute)),
            homework = listOf(ReminderItem("task", midnight + 1)),
        )
        val first = ReminderEngine.evaluate("A", ReminderState(settings), inputs, midnight - minute, deliver = sent)
        assertEquals(2, actions.size)
        assertEquals(midnight, first.nextAt)
        val blocked = ReminderEngine.evaluate("A", first.state, inputs, midnight - 1, deliver = sent)
        assertEquals(ReminderReason.LIMIT, blocked.reason(COURSE))
        val next = ReminderEngine.evaluate("A", blocked.state, inputs, midnight, deliver = sent)
        assertEquals("next", actions.last().item?.id)
        assertEquals(ReminderReason.SENT, next.reason(COURSE))
        assertEquals(3, actions.size)
    }

    @Test fun springForwardSkipsTheMissingQuietEndAndZoneChangesDoNotReplay() {
        val zone = ZoneId.of("America/New_York")
        val at = time("2026-03-08T01:59", zone)
        val end = time("2026-03-08T03:00", zone)
        val settings = all.withRule(COURSE, enabled.copy(quietStart = 60, quietEnd = 150))
        val inputs = ReminderInputs(courses = listOf(ReminderItem("class", end + minute)))
        val quiet = ReminderEngine.evaluate("A", ReminderState(settings), inputs, at, zone, deliver = sent)
        assertEquals(end, quiet.nextAt)
        val awake = ReminderEngine.evaluate("A", quiet.state, inputs, end, zone, deliver = sent)
        val shifted = ReminderEngine.evaluate("A", awake.state, inputs, end, ZoneId.of("UTC"), deliver = sent)
        assertEquals(ReminderReason.DUPLICATE, shifted.reason(COURSE))
        assertEquals(1, actions.size)
    }

    private fun read(
        state: ReminderState,
        value: Double,
        at: Long,
        room: String = "room",
        measured: Long = at,
        deliver: (ReminderAction) -> Boolean = sent,
    ) = ReminderEngine.evaluate("A", state, ReminderInputs(power = PowerReading(value, measured, room)), at, deliver = deliver)

    @Test fun onlyCrossingsFireAndARecoveryMustReachTheHysteresisBoundary() {
        var state = ReminderState(all)
        val values = listOf(19.0, 20.0, 24.9, 25.0, 20.0, 19.9, 0.0, 24.9, 10.0, 25.0, 19.0)
        for ((index, value) in values.withIndex()) state = read(state, value, now + index).state
        assertEquals(listOf(now + 5, now + 10), actions.map { it.event.occurredAt })
        assertEquals(2, actions.map { it.token }.toSet().size)
        assertFalse(state.power!!.armed)
    }

    @Test fun unknownOldAndOutOfOrderReadingsDoNotTriggerOrOverwriteTheBaseline() {
        val high = read(ReminderState(all), 21.0, now)
        val cases = listOf(
            read(high.state, Double.NaN, now + 1),
            read(high.state, -1.0, now + 1),
            read(high.state, 0.0, now + 1, room = ""),
            read(high.state, 0.0, now + 1, measured = now + 2),
            read(high.state, 0.0, now + 1, measured = now - 1),
            read(high.state, 0.0, now + 1, measured = now - 2 * day),
        )
        for (result in cases) {
            assertEquals(ReminderReason.STALE, result.reason(ELECTRICITY))
            assertEquals(high.state.power, result.state.power)
        }
        read(high.state, 10.0, now + 1, room = "different")
        read(high.state, 10.0, now + 2 * day)
        assertTrue(actions.isEmpty())
        // A daily meter row can be refreshed without changing its date.
        read(high.state, 0.0, now + 1, measured = now)
        assertEquals(ELECTRICITY, actions.single().kind)
    }

    @Test fun pendingCrossingSurvivesQuietHoursRebootAndFailedDelivery() {
        val night = time("2026-12-19T23:59")
        val morning = time("2026-12-20T07:00")
        val quiet = enabled.copy(quietStart = 22 * 60, quietEnd = 7 * 60)
        val high = read(ReminderState(all.withRule(ELECTRICITY, quiet)), 30.0, night - minute)
        val low = read(high.state, 18.0, night)
        assertEquals(ReminderReason.QUIET, low.reason(ELECTRICITY))
        assertEquals(morning, low.nextAt)
        val restored = ReminderCodec.decodeState(ReminderCodec.encodeState(low.state), low.state.ownerScope)!!
        val failed = read(restored, 17.0, morning) { actions.add(it); false }
        assertEquals(ReminderReason.FAILED, failed.reason(ELECTRICITY))
        assertEquals(night, failed.state.power?.pendingAt)
        assertEquals(morning + 5 * minute, failed.nextAt)
        val retry = read(failed.state, 17.0, failed.nextAt!!, measured = morning)
        assertEquals(ReminderReason.SENT, retry.reason(ELECTRICITY))
        assertNull(retry.state.power?.pendingAt)
        read(retry.state, 17.0, morning + 10 * minute, measured = morning)
        assertEquals(2, actions.size)
        assertEquals(actions.first().token, actions.last().token)
    }

    @Test fun recoveredOrStaleLowBalanceDoesNotSendAfterQuietHours() {
        val quiet = enabled.copy(quietStart = 10 * 60, quietEnd = 12 * 60)
        val high = read(ReminderState(all.withRule(ELECTRICITY, quiet)), 30.0, now - 1)
        val low = read(high.state, 19.0, now)
        val after = now + 60 * minute
        val recovered = read(low.state, 21.0, after)
        assertNull(recovered.state.power?.pendingAt)
        read(recovered.state, 19.0, after + 1)
        val stale = read(low.state, 19.0, now + 2 * day, measured = now)
        assertNull(stale.state.power)
        assertTrue(actions.isEmpty())
    }

    @Test fun twoCrossingsInOneMeterDayHaveDistinctTokensAndRespectTheQuota() {
        val midnight = time("2026-12-20T00:00")
        val measured = midnight - day
        val settings = all.withRule(ELECTRICITY, enabled.copy(dailyLimit = 1))
        var state = ReminderState(settings)
        for ((i, value) in listOf(21.0, 19.0, 17.0, 25.0, 19.0).withIndex()) {
            state = read(state, value, now + i, measured = measured).state
        }
        assertEquals(ReminderReason.LIMIT, state.last[ELECTRICITY]?.reason)
        assertEquals(midnight, state.last[ELECTRICITY]?.nextAt)
        assertEquals(1, actions.size)
        val restored = ReminderCodec.decodeState(ReminderCodec.encodeState(state), state.ownerScope)!!
        val deferred = read(restored, 19.0, midnight, measured = measured)
        read(deferred.state, 19.0, midnight + 1, measured = measured)
        assertEquals(2, actions.size)
        assertNotEquals(actions.first().token, actions.last().token)
    }

    @Test fun sameBatchReportsPartialFailureAndOnlyRetriesUnsentItems() {
        val items = listOf(ReminderItem("a", now + day - 1), ReminderItem("b", now + day - 1))
        val inputs = ReminderInputs(homework = items)
        val partial = ReminderEngine.evaluate("A", ReminderState(all), inputs, now) { it.item?.id == "a" }
        assertEquals(ReminderReason.PARTIAL_FAILURE, partial.reason(HOMEWORK))
        assertEquals(1, partial.records[HOMEWORK]?.count)
        ReminderEngine.evaluate("A", partial.state, inputs, partial.nextAt!!, deliver = sent)
        assertEquals("b", actions.single().item?.id)
    }

    @Test fun pauseAndNewCrossingOnSameMeterDayAreDistinct() {
        val rule = enabled.copy(threshold = 0.1, hysteresis = 0.2)
        val settings = all.withRule(ELECTRICITY, rule)
        fun measure(state: ReminderState, amount: Double, delta: Long) = ReminderEngine.evaluate(
            "A", state, ReminderInputs(power = PowerReading(amount, now, "room")), now + delta, deliver = sent,
        ).state
        val initial = measure(ReminderState(settings), 0.3, 0)
        val low = measure(initial, 0.05, 1)
        val recovery = measure(low, 0.3, 2)
        assertTrue(recovery.power!!.armed)
        val paused = measure(recovery.copy(settings = settings.copy(paused = true)), 0.3, 3)
        val armed = measure(paused.copy(settings = settings), 0.3, 4)
        measure(armed, 0.05, 5)
        assertEquals(2, actions.map { it.token }.distinct().size)
    }

    @Test fun obsoleteNotificationsAndSchedulingRespectCurrentData() {
        val low = PowerReading(19.0, now, "room")
        assertTrue(isCurrentLowReading(low, enabled, now))
        assertFalse(isCurrentLowReading(low, enabled, now + 2 * day))
        assertFalse(isCurrentLowReading(low.copy(value = 20.0), enabled, now))
        assertFalse(isCurrentLowReading(low, enabled.copy(threshold = 10.0), now))
        assertNull(reminderWakeAt(null, false, now))
        assertEquals(time("2026-12-20T00:00"), reminderWakeAt(null, true, now))
        assertEquals(now + minute, reminderWakeAt(now + minute, true, now))
    }
}
