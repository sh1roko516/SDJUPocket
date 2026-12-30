package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.automation.ReminderKind
import com.sh1roko.sdjupocket.automation.sourceModule
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.school.SchoolService
import com.sh1roko.sdjupocket.school.SchoolServices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModulePreviewTest {
    private val all = ModuleSnapshot()

    @Test fun listsOnlyAffectedRemindersAndPreservesOtherImpacts() {
        for (kind in ReminderKind.entries) {
            val text = all.previewMessage(kind.sourceModule, false)
            assertTrue(text.contains("暂停相关本地提醒"))
            assertTrue(text.contains(kind.title))
            for (other in ReminderKind.entries - kind) assertFalse(text.contains(other.title))
        }
        val power = all.previewMessage(Builtin.Electricity, false)
        assertTrue(power.contains("暂停后台任务"))
        assertTrue(power.contains("暂停显示桌面小组件内容"))
        assertFalse(all.previewMessage(Builtin.Clock, false).contains("本地提醒"))
    }

    @Test fun scheduleViewOnlyChangesWhereAnExistingNotificationOpens() {
        val text = all.previewMessage(Builtin.ScheduleView, false)
        assertFalse(text.contains("暂停相关本地提醒"))
        assertTrue(text.contains("上课提醒仍按原有规则运行"))
        val off = all.changed(Builtin.ScheduleData, false)
        val restored = off.previewMessage(Builtin.ScheduleView, true)
        assertTrue(restored.contains("上课提醒"))
        assertTrue(restored.contains("恢复本地提醒"))
    }

    @Test fun unavailableServicesDoNotTellUsersToEnableDependencies() {
        val harbor = ModuleSnapshot(
            services = SchoolServices(SchoolId("harbor"), setOf(SchoolService.Notices, SchoolService.Schedule)),
        )
        assertEquals("本校未提供", harbor.componentStatus(Builtin.Card))
        assertEquals("本校未提供", harbor.componentStatus(Builtin.Payment))
        assertEquals("已启用", harbor.componentStatus(Builtin.ScheduleView))
        val disabled = harbor.changed(Builtin.ScheduleData, false)
        assertEquals("手动停用", disabled.componentStatus(Builtin.ScheduleData))
        assertEquals("等待依赖", disabled.componentStatus(Builtin.ScheduleView))
        assertEquals("本校未提供", disabled.componentStatus(Builtin.Payment))
    }
}
