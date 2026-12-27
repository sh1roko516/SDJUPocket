package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.runtime.saveable.SaverScope
import com.sh1roko.sdjupocket.automation.ReminderKind
import com.sh1roko.sdjupocket.automation.ReminderRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderDraftTest {
    @Test fun trialEnablesOnlyTheSelectedRuleWithoutChangingTheDraft() {
        for (kind in ReminderKind.entries) {
            val draft = ReminderDraft(kind, ReminderRule())
            draft.limit = "50"
            draft.quiet = true
            draft.start = 23 * 60
            draft.end = 0
            assertNull(draft.problem)
            val settings = draft.trial()
            assertTrue(settings.active)
            assertEquals(listOf(kind), ReminderKind.entries.filter { settings.rule(it).enabled })
            assertEquals(ReminderRule(true, 23 * 60, 0, 50), settings.rule(kind))
            assertFalse(draft.enabled)
            assertEquals(ReminderRule(), draft.original)
            draft.start = 0
            assertNotNull(draft.problem)
            draft.quiet = false
            assertNull(draft.problem)
            assertNull(draft.rule.quietStart)
            assertNull(draft.rule.quietEnd)
        }
    }

    @Test fun invalidInputsDoNotReuseAnEarlierValue() {
        val draft = ReminderDraft(ReminderKind.ELECTRICITY, ReminderRule())
        for (invalid in listOf("", "0", "51", "2.5", "-1")) {
            draft.limit = invalid
            assertNotNull(draft.problem)
            assertFalse(draft.rule.valid)
        }
        draft.limit = "1"
        for (invalid in listOf("", ".", "NaN", "1e3", "0", "-1", "10000.01")) {
            draft.threshold = invalid
            assertNotNull(draft.problem)
            assertFalse(draft.rule.valid)
        }
        draft.threshold = "12.50"
        draft.hysteresis = "0"
        assertNull(draft.problem)
        assertEquals(ReminderRule(dailyLimit = 1, threshold = 12.5, hysteresis = 0.0), draft.rule)
        draft.hysteresis = "-1"
        assertNotNull(draft.problem)
    }

    @Test fun restoreKeepsTheOriginalRuleAndUnfinishedTextSeparate() {
        val saved = ReminderRule(enabled = true, quietStart = 0, quietEnd = 60, threshold = 7.5)
        val draft = ReminderDraft(ReminderKind.ELECTRICITY, saved).apply {
            enabled = false
            end = 120
            limit = ""
            threshold = "10."
            hysteresis = "2.50"
        }
        val scope = object : SaverScope {
            override fun canBeSaved(value: Any) = value is String || value is Boolean || value is Number
        }
        val restored = with(ReminderDraft.saver) {
            requireNotNull(restore(requireNotNull(scope.save(draft))))
        }
        assertEquals(saved, restored.original)
        assertEquals(draft.kind, restored.kind)
        assertEquals("10.", restored.threshold)
        assertEquals("2.50", restored.hysteresis)
        assertEquals("", restored.limit)
        assertNotNull(restored.problem)
        restored.limit = "3"
        assertEquals(ReminderRule(false, 0, 120, 3, 10.0, 2.5), restored.rule)
    }
}
