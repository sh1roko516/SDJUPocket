package com.sh1roko.sdjupocket.automation

import com.sh1roko.sdjupocket.features.study.StudyRegistration
import com.sh1roko.sdjupocket.school.SchoolId
import java.security.MessageDigest

/** Closed catalog. A rule can only send a local notification for its official source. */
internal enum class ReminderKind(val topic: String, val source: String) {
    COURSE("course.upcoming", "official.schedule"),
    HOMEWORK(StudyRegistration.Reminder.topic, StudyRegistration.id),
    ELECTRICITY("electricity.low", "official.electricity"),
}

internal data class ReminderRule(
    val enabled: Boolean = false,
    val quietStart: Int? = null,
    val quietEnd: Int? = null,
    val dailyLimit: Int = 5,
    val threshold: Double = 20.0,
    val hysteresis: Double = 5.0,
) {
    val valid: Boolean get() = dailyLimit in 1..50 &&
        threshold > 0 && threshold <= 10_000 && hysteresis in 0.0..10_000.0 &&
        ((quietStart == null && quietEnd == null) ||
            (quietStart != null && quietStart in 0..1439 && quietEnd != null && quietEnd in 0..1439 &&
                quietStart != quietEnd))
}

internal data class ReminderSettings(
    val paused: Boolean = false,
    val rules: Map<ReminderKind, ReminderRule> = ReminderKind.entries.associateWith { ReminderRule() },
    val routines: List<Routine> = emptyList(),
) {
    val valid: Boolean get() = rules.values.all { it.valid } && routines.size <= Routine.MAX_RULES &&
        routines.all { it.valid } && routines.distinctBy { it.id }.size == routines.size

    fun disabled() = copy(
        rules = rules.mapValues { it.value.copy(enabled = false) },
        routines = routines.map { it.copy(enabled = false) },
    )

    fun rule(kind: ReminderKind) = rules[kind] ?: ReminderRule()
    fun withRule(kind: ReminderKind, rule: ReminderRule) = copy(rules = rules + (kind to rule))
    val active: Boolean get() = !paused &&
        (rules.values.any { it.enabled && it.valid } || routines.any { it.enabled && it.valid })
}

/** Ephemeral inputs. at is the start or confirmed deadline, in epoch milliseconds. */
internal data class ReminderItem(val id: String, val at: Long, val eligible: Boolean = true, val firstSlot: Boolean = false)
internal data class PowerReading(val value: Double, val measuredAt: Long, val sourceId: String)

/** null indicates an unavailable source. A successful query may return an empty list. */
internal data class ReminderInputs(
    val courses: List<ReminderItem>? = null,
    val homework: List<ReminderItem>? = null,
    val power: PowerReading? = null,
    // A cached term can end tonight. Tomorrow may be unavailable even when today is known.
    val courseDays: Set<java.time.LocalDate>? = null,
    val blockedRoutines: Set<String> = emptySet(),
)

internal data class ReminderEvent(
    val eventId: String,
    val topic: String,
    val schemaVersion: Int,
    val ownerScope: String,
    val occurredAt: Long,
    val source: String,
    val revision: String,
    val correlationId: String,
)

internal data class ReminderAction(
    val kind: ReminderKind,
    val token: String,
    val item: ReminderItem?,
    val event: ReminderEvent,
    val condition: RoutineCondition? = null,
    val expiresAt: Long? = null,
)

internal enum class ReminderReason(val label: String) {
    PAUSED("全部提醒已暂停"),
    DISABLED("规则未开启"),
    OWNER_CHANGED("账号已变更，请重新打开提醒设置"),
    CLOCK_ROLLBACK("检测到系统时间回拨，等待时间恢复"),
    INVALID("规则参数无效，请检查设置"),
    UNAVAILABLE("来源未就绪，请检查模块、授权或刷新数据"),
    STALE("读数无效或已过期，请刷新宿舍用电"),
    EMPTY("没有符合条件的事项"),
    EXPIRED("已过提醒时间"),
    WAITING("尚未到提醒时间"),
    ARMED("等待电量降至阈值以下"),
    REARM("等待电量恢复并达到回差"),
    DUPLICATE("已提醒，跳过重复记录"),
    QUIET("当前处于静默时段"),
    LIMIT("今天已达到提醒上限"),
    PERMISSION("没有通知权限，请检查系统设置"),
    FAILED("通知发送失败"),
    PARTIAL_FAILURE("部分通知发送失败，已发送"),
    NOT_MATCHED("条件未满足"),
    WOULD_RECORD("预计记录结果"),
    RECORDED("已记录符合条件的结果"),
    PREVIEW("预计发送提醒"),
    SENT("已发送提醒"),
}

internal data class ReminderRecord(
    val at: Long,
    val reason: ReminderReason,
    val count: Int = 0,
    val nextAt: Long? = null,
)

internal data class ReminderDelivery(val kind: ReminderKind, val sentAt: Long)

/** A low reading during quiet hours remains pending until delivered, superseded or stale. */
internal data class PowerCursor(
    val sourceKey: String,
    val measuredAt: Long,
    val armed: Boolean,
    val pendingAt: Long? = null,
    val crossings: Long = 0,
)

internal data class ReminderState(
    val settings: ReminderSettings = ReminderSettings(),
    val last: Map<ReminderKind, ReminderRecord> = emptyMap(),
    val ownerScope: String = "",
    val evaluatedAt: Long = 0,
    val deliveries: Map<String, ReminderDelivery> = emptyMap(),
    val power: PowerCursor? = null,
    val courseSchool: SchoolId = SchoolId.Sdju,
    val routineRecords: Map<String, ReminderRecord> = emptyMap(),
    val routineRuns: Map<String, Long> = emptyMap(),
) {
    // Keep account-wide budgets but discard outcomes evaluated against a different school.
    fun forSchool(school: SchoolId) =
        if (courseSchool == school) this else copy(courseSchool = school, last = last - ReminderKind.COURSE, routineRecords = emptyMap())
}

internal data class ReminderResult(
    val state: ReminderState,
    val records: Map<ReminderKind, ReminderRecord>,
    val routineRecords: Map<String, ReminderRecord> = state.routineRecords,
) {
    val nextAt: Long? get() = (records.values + routineRecords.values).mapNotNull { it.nextAt }.minOrNull()
}

internal fun reminderDigest(vararg parts: String): String {
    val framed = parts.joinToString("") { "${it.length}:$it" }
    return MessageDigest.getInstance("SHA-256").digest(framed.toByteArray()).toHexString()
}
