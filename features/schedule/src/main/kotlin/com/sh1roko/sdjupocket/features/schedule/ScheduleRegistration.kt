package com.sh1roko.sdjupocket.features.schedule

import com.sh1roko.sdjupocket.platform.api.AccountReader

/** The shared reader and its day card do not depend on the optional week screen. */
object ScheduleRegistration {
    const val id = ScheduleCapabilities.MODULE_ID
    const val title = "课程数据"
    const val description = "共享课表、课程规则、今日课程与桌面课表数据"
    const val day = "day"
    val reader = AccountReader(ScheduleModule(), ScheduleCapabilities.reader, "课程数据与规则投影")
    val widgets = listOf("下一节课", "今日课表", "本周课表")

    /** The host adds native icons, controls navigation and keeps each window's editor state. */
    object View {
        const val id = "official.schedule.view"
        const val title = "课表页面"
        const val description = "周课表、教学日历、课表来源和课程规则编辑"
        const val tab = "$id/week"
        const val tabTitle = "课表"
        const val position = 40

        enum class Page(val key: String, val title: String, val action: String? = null) {
            Calendar("calendar", "教学日历", "open-calendar"),
            Rules("rules", "课程规则"),
            Sources("sources", "课表来源", "open-sources"),
        }
    }
}
