package com.sh1roko.sdjupocket.data.local

/** Persist stable deviations from the original RemoteViews, never the launcher's sampled colors. */
enum class WidgetOption(val id: String, val title: String, val default: Boolean = true) {
    NextPlace("noNextPlace", "显示上课地点"),
    NextSlot("nextSlot", "显示课程时段序号", false),
    Tomorrow("noTomorrow", "今日结束后显示明日首课"),

    DayPlace("noDayPlace", "显示上课地点"),
    DayRemaining("dayRemaining", "隐藏已结束的课程", false),
    DayBadge("noDayBadge", "显示日期和课程数"),

    WeekDates("weekDates", "星期栏显示日期", false),
    WeekSlots("weekSlots", "用时段序号替代上课时间", false),
    WeekPlace("weekPlace", "在课程名下显示教室", false),
    WeekBadge("noWeekBadge", "显示教学周"),

    PowerUsage("noPowerUsage", "显示昨日用电量"),
    PowerDate("noPowerDate", "显示抄表日期"),
    PowerPrecise("powerPrecise", "电量保留两位小数", false);

    companion object {
        fun decode(text: String): Set<WidgetOption> {
            if (text.isEmpty()) return emptySet()
            val ids = text.split(',')
            val flags = ids.map { id -> requireNotNull(entries.find { it.id == id }) }.toSet()
            require(flags.size == ids.size)
            return flags
        }
    }
}

data class WidgetAppearance(
    val monet: Boolean = false,
    val showIcons: Boolean = true,
    val changes: Set<WidgetOption> = emptySet(),
) {
    operator fun get(option: WidgetOption) = option.default xor (option in changes)

    fun set(option: WidgetOption, enabled: Boolean) =
        copy(changes = if (enabled == option.default) changes - option else changes + option)

    fun encode() = WidgetOption.entries.filter { it in changes }.joinToString(",") { it.id }
}
