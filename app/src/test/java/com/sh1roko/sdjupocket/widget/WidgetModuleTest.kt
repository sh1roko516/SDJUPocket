package com.sh1roko.sdjupocket.widget

import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.school.SchoolService
import com.sh1roko.sdjupocket.school.SchoolServices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetModuleTest {
    @Test fun unsupportedWidgetsLeaveTheGalleryAndShowNoOldContentOnTheLauncher() {
        val harbor = ModuleSnapshot(
            services = SchoolServices(SchoolId("harbor"), setOf(SchoolService.Schedule)),
        )
        assertEquals(WidgetKind.entries - WidgetKind.Power, harbor.supportedWidgets())
        assertEquals("本校未提供宿舍用电", WidgetKind.Power.disabledMessage(harbor))
        assertNull(WidgetKind.Week.disabledMessage(harbor))
        val off = harbor.changed(Builtin.ScheduleData, false)
        assertEquals(harbor.supportedWidgets(), off.supportedWidgets())
        assertEquals("课程服务已停用", WidgetKind.Week.disabledMessage(off))
        val empty = ModuleSnapshot(services = SchoolServices(SchoolId("other"), emptySet()))
        assertEquals(emptyList<WidgetKind>(), empty.supportedWidgets())
        assertEquals("本校未提供课表", WidgetKind.Next.disabledMessage(empty))
        assertEquals(WidgetKind.entries, ModuleSnapshot().supportedWidgets())
    }

    @Test fun hidingTheTimetableDoesNotDisableCourseWidgets() {
        val hiddenView = ModuleSnapshot().changed(Builtin.ScheduleView, false)
        WidgetKind.entries.forEach { assertNull(it.disabledMessage(hiddenView)) }
        val withoutData = hiddenView.changed(Builtin.ScheduleData, false)
        for (kind in WidgetKind.entries - WidgetKind.Power) {
            assertEquals("课程服务已停用", kind.disabledMessage(withoutData))
        }
        assertNull(WidgetKind.Power.disabledMessage(withoutData))
    }

    @Test fun powerIsHiddenIndependentlyAndRestoredAfterRestart() {
        val disabled = ModuleSnapshot(setOf(Builtin.Electricity.id))
        assertEquals("宿舍用电已停用", WidgetKind.Power.disabledMessage(disabled))
        assertNull(WidgetKind.Day.disabledMessage(disabled))
        val enabled = disabled.changed(Builtin.Electricity, true)
        assertNull(WidgetKind.Power.disabledMessage(ModuleSnapshot(enabled.disabled)))
    }
}
