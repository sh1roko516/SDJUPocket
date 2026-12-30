package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.runtime.saveable.SaverScope
import com.sh1roko.sdjupocket.automation.ReminderReason
import com.sh1roko.sdjupocket.automation.ReminderRecord
import com.sh1roko.sdjupocket.automation.ReminderSettings
import com.sh1roko.sdjupocket.automation.ReminderState
import com.sh1roko.sdjupocket.automation.RoutineClock
import java.time.Instant
import java.time.ZoneOffset
import com.sh1roko.sdjupocket.automation.Routine
import com.sh1roko.sdjupocket.automation.RoutineAction
import com.sh1roko.sdjupocket.automation.RoutineCondition
import org.junit.Assert.*
import org.junit.Test

class RoutineDraftTest {
    private fun recreate(draft: RoutineDraft): RoutineDraft {
        val scope = object : SaverScope {
            override fun canBeSaved(value: Any) = value is String || value is Boolean || value is Number
        }
        return with(RoutineDraft.saver) { requireNotNull(restore(requireNotNull(scope.save(draft)))) }
    }

    @Test fun newRuleSurvivesRotationAndNeverEnablesItself() {
        val draft = RoutineDraft(null)
        assertFalse(draft.changed)
        assertEquals("每天", draft.form.days.repeatLabel())
        assertEquals("21:00", draft.form.timeLabel)
        assertEquals(setOf(RoutineCondition.FIRST_TOMORROW), draft.form.conditions)
        assertEquals(draft.form, recreate(draft).applyTo(ReminderSettings()).routines.single())
        assertFalse(draft.form.enabled)
        draft.form = draft.form.copy(
            all = false, days = setOf(7, 1), minute = 5,
            action = RoutineAction.RECORD, conditions = setOf(RoutineCondition.LOW, RoutineCondition.DUE),
        )
        draft.threshold = "2.50"
        val copy = recreate(draft)
        assertNull(copy.original)
        assertEquals("2.50", copy.threshold)
        assertEquals(draft.rule, copy.rule)
        assertEquals("周一、周日", copy.form.days.repeatLabel())
        assertEquals("00:05", copy.form.timeLabel)
        assertEquals("${RoutineCondition.DUE.label} 或 剩余电量低于 2.5 度", copy.rule.summary())
        assertTrue(copy.changed)
    }

    @Test fun unfinishedInputIsNeverReplacedByAPreviousValue() {
        val original = Routine(conditions = setOf(RoutineCondition.LOW), threshold = 8.0)
        val draft = RoutineDraft(original)
        for (invalid in listOf("", ".", "-1", "0", "NaN", "1e2", "10000.01")) {
            draft.threshold = invalid
            val copy = recreate(draft)
            assertEquals(invalid, copy.threshold)
            assertNotNull(copy.problem)
            assertFalse(copy.rule.valid)
        }
        draft.form = draft.form.copy(conditions = emptySet(), days = emptySet())
        val restored = recreate(draft)
        assertEquals(original, restored.original)
        assertNotNull(restored.problem)
        restored.form = restored.form.copy(days = setOf(4))
        assertNotNull(restored.problem)
        restored.form = restored.form.copy(conditions = setOf(RoutineCondition.TODAY))
        assertNull(restored.problem)
        assertEquals(8.0, restored.rule.threshold, 0.0)
    }

    @Test fun projectedPlanHonorsTheExecutionWindowAndNeverReplaysTheDay() {
        val rule = Routine(enabled = true, action = RoutineAction.RECORD)
        val zone = ZoneOffset.UTC
        val clock = RoutineClock(Instant.parse("2026-12-31T21:30:00Z").toEpochMilli(), zone)
        val state = ReminderState(settings = ReminderSettings(routines = listOf(rule)))
        assertEquals("已到点，等待检查", rule.statusText(state, clock, zone, true, false))
        assertEquals("预计下次检查 01-01 21:00", rule.statusText(state, RoutineClock(1, zone), zone, true, false))
        val done = state.copy(routineRuns = mapOf(rule.id to clock.now))
        assertEquals("预计下次检查 01-01 21:00", rule.statusText(done, clock, zone, true, false))
        val later = rule.copy(minute = 22 * 60)
        assertEquals("预计下次检查 01-01 22:00", later.statusText(done, clock, zone, true, false))
        assertNull(rule.statusText(done, clock, zone, false, false))
        assertNull(rule.statusText(state.copy(settings = state.settings.copy(paused = true)), clock, zone, true, true))
        val record = ReminderRecord(clock.now, ReminderReason.RECORDED, 1, clock.next(rule))
        val stale = done.copy(routineRecords = mapOf(rule.id to record))
        assertEquals("12-31 21:30 · 已记录符合条件的结果", rule.statusText(stale, clock, zone, false, false))
    }

    @Test fun editReplacesInPlaceAndRejectsConcurrentChanges() {
        val before = Routine()
        val after = Routine()
        val draft = RoutineDraft(after)
        draft.form = after.copy(enabled = true)
        val settings = ReminderSettings(paused = true, routines = listOf(before, after))
        val result = recreate(draft).applyTo(settings)
        assertEquals(settings.copy(routines = listOf(before, draft.form)), result)
        assertNotNull(draft.conflict(result))
        assertNotNull(draft.conflict(settings.copy(routines = listOf(before))))
        assertTrue(runCatching { draft.applyTo(result, remove = true) }.isFailure)
        assertEquals(listOf(before), draft.applyTo(settings, remove = true).routines)
        val full = ReminderSettings(routines = List(Routine.MAX_RULES) { Routine() })
        assertNotNull(RoutineDraft(null).conflict(full))
    }
}
