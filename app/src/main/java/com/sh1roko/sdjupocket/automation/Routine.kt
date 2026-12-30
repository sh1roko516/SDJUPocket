package com.sh1roko.sdjupocket.automation

import java.util.UUID

/** The order also determines the destination when multiple conditions match. */
internal enum class RoutineCondition(val label: String, val kind: ReminderKind) {
    TODAY("今天还有课未开始", ReminderKind.COURSE),
    TOMORROW("明天有课", ReminderKind.COURSE),
    FIRST_TOMORROW("明天第一节有课", ReminderKind.COURSE),
    DUE("有待交作业将在 24 小时内截止", ReminderKind.HOMEWORK),
    LOW("宿舍剩余电量低于阈值", ReminderKind.ELECTRICITY),
}

internal enum class RoutineAction(val label: String) {
    NOTIFY("发送本地通知"),
    RECORD("仅记录结果"),
}

/** Minute of day and ISO weekdays in the campus timezone, independent of the device timezone. */
internal data class Routine(
    val id: String = UUID.randomUUID().toString(),
    val enabled: Boolean = false,
    val minute: Int = 21 * 60,
    val days: Set<Int> = (1..7).toSet(),
    val conditions: Set<RoutineCondition> = setOf(RoutineCondition.FIRST_TOMORROW),
    val all: Boolean = true,
    val threshold: Double = 20.0,
    val action: RoutineAction = RoutineAction.NOTIFY,
) {
    val valid: Boolean get() = identifier.matches(id) && minute in 0..1439 &&
        days.isNotEmpty() && days.all { it in 1..7 } && conditions.isNotEmpty() &&
        threshold > 0.0 && threshold <= 10_000.0

    companion object {
        const val MAX_RULES = 8
        private val identifier = Regex("[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}")
    }
}

internal data class RoutineTrial(
    val reason: ReminderReason,
    val matches: Map<RoutineCondition, Boolean?>,
    val nextAt: Long,
)
