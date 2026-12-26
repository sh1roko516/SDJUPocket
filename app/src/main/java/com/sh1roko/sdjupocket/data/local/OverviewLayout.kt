package com.sh1roko.sdjupocket.data.local

/** Stable storage IDs are independent of translations and the default order. */
enum class OverviewItem(val id: String, val title: String) {
    Clock("clock", "时钟"),
    Schedule("schedule", "今日课表"),
    Homework("homework", "作业"),
    Exams("exams", "考试安排"),
    Electricity("electricity", "宿舍电量"),
    Card("card", "校园卡"),
    Station("station", "菜鸟驿站"),
    Plan("plan", "培养方案"),
}

/** IDs describe the deviation from the original card, so old layouts need no migration. */
enum class OverviewOption(
    val card: OverviewItem,
    val id: String,
    val title: String,
    val default: Boolean = true,
) {
    ChineseClock(OverviewItem.Clock, "chineseClock", "启用汉字时钟", false),
    Hour24(OverviewItem.Clock, "clock12", "24 小时制"),
    Seconds(OverviewItem.Clock, "seconds", "显示秒钟", false),
    ClockMotion(OverviewItem.Clock, "noClockMotion", "时间切换动画"),
    Dial(OverviewItem.Clock, "noDial", "显示指针表盘"),
    HandMotion(OverviewItem.Clock, "noHandMotion", "指针动画"),
    Date(OverviewItem.Clock, "noDate", "显示日期和星期"),
    Week(OverviewItem.Clock, "noWeek", "显示教学周"),

    Courses(OverviewItem.Schedule, "summaryOnly", "显示今日课程列表"),
    EndTime(OverviewItem.Schedule, "endTime", "显示下课时间", false),
    Teacher(OverviewItem.Schedule, "teacher", "显示任课教师", false),

    Course(OverviewItem.Homework, "noCourse", "显示所属课程"),
    Deadline(OverviewItem.Homework, "noDeadline", "显示完整截止时间"),

    ExamPlace(OverviewItem.Exams, "noExamPlace", "显示考试地点"),
    ExamType(OverviewItem.Exams, "noExamType", "显示考试类型"),

    Room(OverviewItem.Electricity, "noRoom", "显示房间号"),
    Estimate(OverviewItem.Electricity, "noEstimate", "显示预计可用天数"),

    Balance(OverviewItem.Card, "noBalance", "显示余额"),
    Spending(OverviewItem.Card, "noSpending", "显示今日消费"),

    Progress(OverviewItem.Plan, "noProgress", "显示学分进度条"),
    PlanName(OverviewItem.Plan, "noPlanName", "显示培养方案名称"),
    CreditDetails(OverviewItem.Plan, "noCredits", "显示在读和未完成学分"),
}

data class OverviewOptions(private val changes: Set<OverviewOption> = emptySet()) {
    private fun configured(option: OverviewOption) = option.default xor (option in changes)

    // Mask incompatible options at read time, keeping the user's digital clock settings intact.
    fun isAvailable(option: OverviewOption): Boolean = when (option) {
        OverviewOption.Hour24, OverviewOption.Seconds -> !configured(OverviewOption.ChineseClock)
        else -> true
    }

    operator fun get(option: OverviewOption): Boolean =
        isAvailable(option) && configured(option)

    fun set(option: OverviewOption, enabled: Boolean) =
        copy(changes = if (enabled == option.default) changes - option else changes + option)

    fun customized(card: OverviewItem) = changes.any { it.card == card }

    fun reset(card: OverviewItem) = copy(changes = changes.filterNot { it.card == card }.toSet())

    fun encode() = OverviewOption.entries.filter { it in changes }.joinToString(",") { it.id }

    companion object {
        fun decode(text: String): OverviewOptions {
            if (text.isEmpty()) return OverviewOptions()
            val flags = text.split(',').map { id -> OverviewOption.entries.single { it.id == id } }
            require(flags.distinct().size == flags.size)
            return OverviewOptions(flags.toSet())
        }
    }
}

data class OverviewLayout(
    val order: List<OverviewItem> = OverviewItem.entries,
    val hidden: Set<OverviewItem> = emptySet(),
    val options: OverviewOptions = OverviewOptions(),
) {
    init {
        require(order.size == OverviewItem.entries.size && order.toSet().size == order.size)
    }

    val visible = order.filterNot(hidden::contains)

    fun show(item: OverviewItem, enabled: Boolean) =
        copy(hidden = if (enabled) hidden - item else hidden + item)

    fun move(item: OverviewItem, to: Int): OverviewLayout {
        val list = order.toMutableList()
        list.remove(item)
        list.add(to.coerceIn(order.indices), item)
        return copy(order = list)
    }

    // The same field is used by SettingsStore and the encrypted appearance backup.
    fun encode(): String {
        val cards = order.joinToString(",") { if (it in hidden) "-" + it.id else it.id }
        val flags = options.encode()
        return if (flags.isEmpty()) cards else "$cards|$flags"
    }

    companion object {
        fun decode(text: String): OverviewLayout {
            val hidden = mutableSetOf<OverviewItem>()
            val options = OverviewOptions.decode(text.substringAfter('|', ""))
            val items = text.substringBefore('|').split(',').map { token ->
                val item = OverviewItem.entries.single { it.id == token.removePrefix("-") }
                if (token.startsWith("-")) hidden.add(item)
                item
            }
            // Don't silently enable new network cards when restoring a custom layout.
            val missing = OverviewItem.entries - items.toSet()
            return OverviewLayout(items + missing, hidden + missing, options)
        }
    }
}
