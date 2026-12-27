package com.sh1roko.sdjupocket.widget

import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetModuleTest {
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
