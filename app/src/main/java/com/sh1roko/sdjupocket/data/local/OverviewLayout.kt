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

data class OverviewLayout(
    val order: List<OverviewItem> = OverviewItem.entries,
    val hidden: Set<OverviewItem> = emptySet(),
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

    fun encode() = order.joinToString(",") { if (it in hidden) "-" + it.id else it.id }

    companion object {
        fun decode(text: String): OverviewLayout {
            val hidden = mutableSetOf<OverviewItem>()
            val items = text.split(',').map { token ->
                val item = OverviewItem.entries.single { it.id == token.removePrefix("-") }
                if (token.startsWith("-")) hidden.add(item)
                item
            }
            // Don't silently enable new network cards when restoring a custom layout.
            val missing = OverviewItem.entries - items.toSet()
            return OverviewLayout(items + missing, hidden + missing)
        }
    }
}
