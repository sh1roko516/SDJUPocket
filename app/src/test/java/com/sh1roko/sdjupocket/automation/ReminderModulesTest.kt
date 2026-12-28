package com.sh1roko.sdjupocket.automation

import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderModulesTest {
    @Test fun switchingTheDestinationDoesNotInvalidateACourseTrialOrPromiseAPageAtTapTime() {
        val modules = ModuleSnapshot()
        val noTimetable = modules.changed(Builtin.ScheduleView, false)
        val kind = ReminderKind.COURSE
        assertNotNull(kind.trialActivation(modules))
        assertSame(kind.trialActivation(modules), kind.trialActivation(noTimetable))
        assertEquals("有课即将开始，点此查看", kind.notificationText)
        assertTrue(ReminderKind.entries.all { it.notificationText.endsWith("点此查看") })
    }

    @Test fun everySourceRetiresOldResultsEvenWhenQuicklyReenabled() {
        val modules = ModuleSnapshot()
        for (kind in ReminderKind.entries) {
            val before = kind.trialActivation(modules)
            assertNotNull(before)
            val off = modules.changed(kind.sourceModule, false)
            assertNull(kind.trialActivation(off))
            val restored = off.changed(kind.sourceModule, true)
            assertNotNull(kind.trialActivation(restored))
            assertNotSame(before, kind.trialActivation(restored))
            for (other in ReminderKind.entries - kind) {
                assertSame(other.trialActivation(modules), other.trialActivation(restored))
            }
        }
    }
}
