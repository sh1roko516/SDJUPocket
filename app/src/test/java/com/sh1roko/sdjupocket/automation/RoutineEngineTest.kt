package com.sh1roko.sdjupocket.automation

import com.sh1roko.sdjupocket.automation.RoutineCondition.*
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.school.SchoolId
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class RoutineEngineTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private fun at(iso: String) = Instant.parse(iso).toEpochMilli()
    private val now = at("2026-09-20T13:00:00Z") // Sunday at 21:00
    private val hour = 3_600_000L
    private val rule = Routine(enabled = true)
    private val lesson = ReminderItem("course-a", now + 11 * hour, firstSlot = true)
    private val inputs = ReminderInputs(listOf(lesson), emptyList(), PowerReading(0.0, now, "r"))
    private val state = ReminderState(settings = ReminderSettings(routines = listOf(rule)))
    private val clock = RoutineClock(now, zone)
    private val sent = mutableListOf<ReminderAction>()
    private fun check(
        current: ReminderState = state, time: Long = now, data: ReminderInputs = inputs, allowed: Boolean = true,
    ) = ReminderEngine.evaluate("user", current, data, time, zone, allowed, deliver = sent::add)

    @Test fun schedulesOneCampusDayAtATimeIncludingAcrossGapsAndOverlaps() {
        val weekdays = rule.copy(days = (1..5).toSet())
        assertNull(clock.due(weekdays))
        assertEquals(now + 24 * hour, clock.next(weekdays))
        assertEquals(now + 7 * 24 * hour, clock.next(rule.copy(days = setOf(7))))
        val ny = ZoneId.of("America/New_York")
        val gap = RoutineClock(at("2026-03-08T05:30:00Z"), ny)
        assertEquals(at("2026-03-08T07:00:00Z"), gap.next(rule.copy(minute = 150)))
        val repeat = rule.copy(minute = 90)
        assertNotNull(RoutineClock(at("2026-11-01T05:30:00Z"), ny).due(repeat))
        assertNull(RoutineClock(at("2026-11-01T06:30:00Z"), ny).due(repeat))
    }

    @Test fun timerWaitsForItsOwnWindowAndDoesNotWakeDisabledSources() {
        val settings = state.settings
        val modules = ModuleSnapshot()
        assertTrue(settings.activeSources(modules).isEmpty())
        assertEquals(setOf(ReminderKind.COURSE), settings.dueSources(clock, modules))
        assertTrue(settings.dueSources(clock, modules.changed(Builtin.ScheduleData, false)).isEmpty())
        assertTrue(settings.dueSources(RoutineClock(now - 1, zone), modules).isEmpty())
        assertTrue(settings.copy(paused = true).dueSources(clock, modules).isEmpty())
        assertEquals(now, check(time = now - 1).nextAt)
        assertEquals(now + 24 * hour, check(time = now + hour).nextAt)
        assertNull(check(state.copy(settings = settings.copy(paused = true))).nextAt)
        val late = rule.copy(minute = 23 * 60 + 50)
        assertNull(RoutineClock(now + 3 * hour, zone).due(late))
        assertTrue(sent.isEmpty())
        check(time = now + hour - 1)
        assertEquals(FIRST_TOMORROW, sent.single().condition)
        assertEquals(lesson, sent.single().item)
        assertEquals(now + hour, sent.single().expiresAt)
    }

    @Test fun matchingUsesActualFirstSlotNotTheEarliestAvailableClassAndRespectsDayCoverage() {
        val afternoon = inputs.copy(courses = listOf(lesson.copy(firstSlot = false)))
        val both = rule.copy(conditions = setOf(TODAY, TOMORROW, FIRST_TOMORROW, DUE, LOW))
        assertEquals(mapOf(TODAY to false, TOMORROW to true, FIRST_TOMORROW to false, DUE to false, LOW to true),
            RoutineEngine.trial(both, afternoon, clock).matches)
        val missing = inputs.copy(courseDays = setOf(LocalDate.parse("2026-09-20")))
        assertEquals(ReminderReason.UNAVAILABLE, RoutineEngine.trial(rule, missing, clock).reason)
        assertEquals(ReminderReason.NOT_MATCHED, RoutineEngine.trial(rule, afternoon, clock).reason)
        val today = inputs.copy(courses = listOf(ReminderItem("now", now)))
        assertEquals(false, RoutineEngine.trial(both, today, clock).matches[TODAY])
    }

    @Test fun allAndAnyAreThreeValuedAndPreviewCannotSendOrConsumeAnOccurrence() {
        val both = rule.copy(conditions = setOf(LOW, DUE), enabled = false)
        val missing = inputs.copy(homework = null)
        assertEquals(ReminderReason.UNAVAILABLE, RoutineEngine.trial(both, missing, clock).reason)
        assertEquals(ReminderReason.PREVIEW, RoutineEngine.trial(both.copy(all = false), missing, clock).reason)
        assertEquals(ReminderReason.STALE, RoutineEngine.trial(both.copy(all = false),
            inputs.copy(power = PowerReading(0.0, now - 48 * hour, "r")), clock).reason)
        val entries = listOf(ReminderItem("past", now), ReminderItem("done", now + 1, false), ReminderItem("late", now + 24 * hour))
        assertEquals(false, RoutineEngine.trial(both, inputs.copy(homework = entries), clock).matches[DUE])
        assertEquals(ReminderReason.PREVIEW, RoutineEngine.trial(both,
            inputs.copy(homework = entries + ReminderItem("due", now + 24 * hour - 1)), clock).reason)
        val result = ReminderEngine.evaluate("user", state, inputs, now, preview = true, deliver = sent::add)
        assertSame(state, result.state)
        assertTrue(sent.isEmpty())
        assertEquals(ReminderReason.PREVIEW, result.routineRecords.getValue(rule.id).reason)
    }

    @Test fun recordOnlyDoesNotNeedNotificationPermissionOrShareLegacyBudget() {
        val other = rule.copy(id = Routine().id, action = RoutineAction.RECORD)
        val start = state.copy(settings = ReminderSettings(routines = listOf(rule, other)))
        val result = check(start, allowed = false)
        assertEquals(ReminderReason.PERMISSION, result.routineRecords.getValue(rule.id).reason)
        assertEquals(ReminderReason.RECORDED, result.routineRecords.getValue(other.id).reason)
        assertEquals(now + 24 * hour, result.nextAt)
        assertEquals(mapOf(other.id to now), result.state.routineRuns)
        assertTrue(result.state.deliveries.isEmpty() && sent.isEmpty())
        val retried = check(result.state, now + 1)
        assertEquals(1, sent.size)
        assertEquals(2, retried.state.routineRuns.size)
    }

    @Test fun restartRetainsBudgetAndChangingTimeOrSchoolDoesNotReplay() {
        val first = check()
        val restored = requireNotNull(ReminderCodec.decodeState(ReminderCodec.encodeState(first.state), reminderDigest("user")))
        assertEquals(first.state, restored)
        val moved = restored.copy(settings = ReminderSettings(routines = listOf(rule.copy(minute = rule.minute + 1))))
        assertEquals(now + 24 * hour + 60_000L, check(moved, now + 10).nextAt)
        check(moved.forSchool(SchoolId("harbor")), now + 90_000L)
        assertEquals(1, sent.size)
        assertEquals(ReminderReason.CLOCK_ROLLBACK, check(restored, now - 1).routineRecords[rule.id]?.reason)
        val wrong = ReminderEngine.evaluate("other", restored, inputs, now, deliver = sent::add)
        assertEquals(ReminderReason.OWNER_CHANGED, wrong.routineRecords[rule.id]?.reason)
        assertEquals(1, sent.size)
    }

    @Test fun notificationKeepsItsOriginalMatchWhenMoreConditionsOrEarlierItemsAppear() {
        val any = rule.copy(conditions = setOf(FIRST_TOMORROW, DUE), all = false)
        val task = ReminderItem("original", now + hour)
        val more = inputs.copy(homework = listOf(task.copy(id = "earlier", at = now + 1), task))
        val scope = task.notificationScope()
        assertTrue(RoutineEngine.stillMatches(any, DUE, scope, more, clock))
        assertFalse(RoutineEngine.stillMatches(any, DUE, scope, inputs, clock))
        assertFalse(RoutineEngine.stillMatches(any, DUE, scope, more, RoutineClock(now + hour, zone)))
        assertFalse(RoutineEngine.stillMatches(any.copy(all = true), DUE, scope, more.copy(courses = null), clock))
        assertFalse(RoutineEngine.stillMatches(any.copy(enabled = false), DUE, scope, more, clock))
    }

    @Test fun switchingOffRequiredModuleStopsTimerButIndependentAlternativeStillWorks() {
        val off = ModuleSnapshot().changed(Builtin.ScheduleData, false)
        val all = rule.copy(conditions = setOf(FIRST_TOMORROW, LOW))
        val any = all.copy(all = false)
        assertFalse(all.available(off))
        assertTrue(any.available(off))
        assertTrue(ReminderSettings(routines = listOf(all)).dueSources(clock, off).isEmpty())
        assertEquals(setOf(ReminderKind.ELECTRICITY), ReminderSettings(routines = listOf(any)).dueSources(clock, off))
        val disabled = check(data = inputs.copy(blockedRoutines = setOf(rule.id)))
        assertNull(disabled.nextAt)
        assertTrue(sent.isEmpty())
        check(state.copy(settings = ReminderSettings(routines = listOf(any))), data = inputs.copy(courses = null))
        assertEquals(LOW, sent.single().condition)
    }

    @Test fun failureRetriesAndInterruptedSaveCheckpointsSuccessfulNotificationOnly() {
        val failed = ReminderEngine.evaluate("user", state, inputs, now, deliver = { false })
        assertEquals(now + 300_000, failed.nextAt)
        assertTrue(failed.state.routineRuns.isEmpty())
        assertEquals(failed.routineRecords, check(failed.state, now + 60_000).routineRecords)
        assertTrue(sent.isEmpty())
        var saved: ReminderState? = null
        val prior = failed.state
        assertThrows(IllegalStateException::class.java) {
            ReminderReceipts.run(prior, now + 300_000, { saved = it }) { receipts ->
                ReminderEngine.evaluate("user", prior, inputs, now + 300_000, receipts = receipts, deliver = sent::add)
                error("interrupted")
            }
        }
        val recovered = requireNotNull(saved)
        assertEquals(now + 300_000, recovered.routineRuns[rule.id])
        check(recovered, now + 600_000)
        assertEquals(1, sent.size)
    }
}
