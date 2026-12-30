package com.sh1roko.sdjupocket.automation

import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.school.SchoolService
import com.sh1roko.sdjupocket.school.SchoolServices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderModulesTest {
    @Test fun schoolGatesDoNotRemovePreferencesOrAffectIndependentHomework() {
        val power = ReminderKind.ELECTRICITY
        val course = ReminderKind.COURSE
        val homework = ReminderKind.HOMEWORK
        val settings = ReminderSettings(rules = ReminderKind.entries.associateWith { ReminderRule(enabled = true) })
        val home = ModuleSnapshot()
        val other = ModuleSnapshot(
            previous = home,
            services = SchoolServices(SchoolId("harbor"), setOf(SchoolService.Schedule)),
        )
        assertEquals(listOf(course, homework), other.supportedReminders())
        assertEquals(setOf(course, homework), settings.activeSources(other))
        assertNull(power.trialActivation(other))
        assertNotSame(course.trialActivation(home), course.trialActivation(other))
        assertSame(homework.trialActivation(home), homework.trialActivation(other))
        val disabled = other.changed(Builtin.ScheduleData, false)
        assertEquals(other.supportedReminders(), disabled.supportedReminders())
        assertEquals(setOf(homework), settings.activeSources(disabled))
        val edited = settings.withRule(homework, ReminderRule(enabled = false))
        assertTrue(edited.activeSources(disabled).isEmpty())
        assertEquals(setOf(power, course), edited.activeSources(home))
    }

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
