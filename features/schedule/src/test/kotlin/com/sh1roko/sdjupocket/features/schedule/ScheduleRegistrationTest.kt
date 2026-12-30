package com.sh1roko.sdjupocket.features.schedule

import com.sh1roko.sdjupocket.features.schedule.ScheduleRegistration.View
import com.sh1roko.sdjupocket.platform.api.Scope
import org.junit.Assert.*
import org.junit.Test

class ScheduleRegistrationTest {
    @Test fun dayProjectionAndReaderAreAvailableWithoutAWeekPage() {
        with(ScheduleRegistration) {
            val descriptor = reader.module.descriptor
            assertEquals(id, descriptor.id)
            assertEquals(Scope.ACCOUNT, descriptor.scope)
            assertSame(ScheduleCapabilities.reader, reader.offer)
            assertEquals(listOf(reader.offer), descriptor.provides)
            assertEquals(listOf(ScheduleCapabilities.sourceNeed), descriptor.requires)
            assertEquals(listOf(ScheduleCapabilities.refreshNeed), descriptor.optional)
            assertEquals("official.schedule/day", "$id/$day")
            assertEquals(3, widgets.distinct().size)
        }
    }

    @Test fun calendarAndSourcesCanBeOpenedWithoutAnActiveCourse() {
        assertNotEquals(ScheduleRegistration.id, View.id)
        assertEquals("official.schedule.view/week", View.tab)
        assertEquals(listOf("calendar", "rules", "sources"), View.Page.entries.map { it.key })
        assertEquals(listOf("open-calendar", null, "open-sources"), View.Page.entries.map { it.action })
    }
}
