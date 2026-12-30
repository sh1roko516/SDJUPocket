package com.sh1roko.sdjupocket.automation

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private const val HOUR = 3_600_000L

/** One wall-clock occurrence per selected campus date, including clock changes. */
internal class RoutineClock(val now: Long, private val zone: ZoneId) {
    val today: LocalDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val dayStart = today.atStartOfDay(zone).toInstant().toEpochMilli()
    val midnight = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val following = today.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun start(date: LocalDate, rule: Routine): Long? {
        if (date.dayOfWeek.value !in rule.days) return null
        val local = date.atStartOfDay().plusMinutes(rule.minute.toLong())
        // The first valid instant after a gap, the earlier offset during an overlap.
        val time = zone.rules.getTransition(local)?.takeIf { it.isGap }?.dateTimeAfter ?: local
        return time.takeIf { it.toLocalDate() == date }?.atZone(zone)?.toInstant()?.toEpochMilli()
    }

    fun due(rule: Routine): Long? = start(today, rule)?.takeIf { now >= it && now - it < HOUR }

    fun next(rule: Routine, skipToday: Boolean = false): Long {
        require(rule.valid)
        for (offset in (if (skipToday) 1L else 0L)..14L) {
            val start = start(today.plusDays(offset), rule)
            if (start != null && start > now) return start
        }
        error("无有效的执行日期")
    }
}

internal fun ReminderItem.notificationScope() = reminderDigest(id, at.toString())

private data class Match(val condition: RoutineCondition, val item: ReminderItem? = null)

/** A missing source is unknown. Only a confirmed match can select a notification destination. */
private class Conditions(
    rule: Routine, inputs: ReminderInputs, clock: RoutineClock,
    original: RoutineCondition? = null, originalScope: String? = null,
) {
    val matches = linkedMapOf<RoutineCondition, Boolean?>()
    val reason: ReminderReason
    val first: Match?

    init {
        val now = clock.now
        var stale = false
        var match: Match? = null
        for (condition in RoutineCondition.entries) {
            if (condition !in rule.conditions) continue
            // When checking a posted notification, a newly added earlier item must not displace its target.
            fun relevant(item: ReminderItem): Boolean = item.eligible && item.id.isNotBlank() &&
                item.at > now && (condition != original || item.notificationScope() == originalScope)
            var item: ReminderItem? = null
            val result = when (condition) {
                RoutineCondition.LOW -> inputs.power?.let { reading ->
                    if (reading.sourceId.isBlank() || !reading.value.isFinite() || reading.value < 0 ||
                        reading.measuredAt !in 1..now || now - reading.measuredAt >= 48 * HOUR
                    ) {
                        stale = true
                        null
                    } else reading.value < rule.threshold &&
                        (condition != original || reminderDigest(reading.sourceId) == originalScope)
                }
                RoutineCondition.DUE -> inputs.homework?.let { items ->
                    item = items.asSequence().filter {
                        relevant(it) && it.at - now < 24 * HOUR
                    }.minByOrNull { it.at }
                    item != null
                }
                RoutineCondition.TODAY, RoutineCondition.TOMORROW, RoutineCondition.FIRST_TOMORROW -> {
                    val today = condition == RoutineCondition.TODAY
                    val day = if (today) clock.today else clock.today.plusDays(1)
                    if (inputs.courses == null || inputs.courseDays?.contains(day) == false) null else {
                        item = inputs.courses.asSequence().filter {
                            relevant(it) &&
                                (if (today) it.at < clock.midnight else it.at in clock.midnight until clock.following) &&
                                (condition != RoutineCondition.FIRST_TOMORROW || it.firstSlot)
                        }.minByOrNull { it.at }
                        item != null
                    }
                }
            }
            matches[condition] = result
            if (result == true && match == null) match = Match(condition, item)
        }
        first = match.takeIf { !rule.all || matches.values.all { value -> value == true } }
        reason = when {
            first != null -> if (rule.action == RoutineAction.RECORD) ReminderReason.WOULD_RECORD else ReminderReason.PREVIEW
            rule.all && false in matches.values -> ReminderReason.NOT_MATCHED
            stale -> ReminderReason.STALE
            null in matches.values -> ReminderReason.UNAVAILABLE
            else -> ReminderReason.NOT_MATCHED
        }
    }
}

internal object RoutineEngine {
    /** Simulate a trigger right now without consuming the day's occurrence or sending anything. */
    fun trial(rule: Routine, inputs: ReminderInputs, clock: RoutineClock): RoutineTrial {
        require(rule.valid) { "请检查定时规则" }
        val result = Conditions(rule, inputs, clock)
        return RoutineTrial(result.reason, result.matches, clock.next(rule))
    }

    fun token(scope: String, rule: Routine, clock: RoutineClock): String =
        reminderDigest(reminderDigest(scope, "routine", rule.id), clock.today.toString())

    /** Recheck the original condition and occurrence, even if another condition now matches first. */
    fun stillMatches(
        rule: Routine, condition: RoutineCondition, originalScope: String, inputs: ReminderInputs, clock: RoutineClock,
    ): Boolean {
        if (!rule.valid || !rule.enabled || rule.action != RoutineAction.NOTIFY || rule.id in inputs.blockedRoutines ||
            condition !in rule.conditions || clock.due(rule) == null
        ) return false
        val current = Conditions(rule, inputs, clock, condition, originalScope).matches
        return current[condition] == true && (!rule.all || current.values.all { it == true })
    }

    private fun notice(scope: String, rule: Routine, match: Match, start: Long, clock: RoutineClock): ReminderAction {
        val kind = match.condition.kind
        val correlation = reminderDigest(scope, "routine", rule.id)
        // Editing the trigger time, condition or action cannot grant another run on this date.
        val token = token(scope, rule, clock)
        val event = ReminderEvent(token, "routine.scheduled", 1, scope, start, kind.source, "1", correlation)
        return ReminderAction(kind, token, match.item, event, match.condition, minOf(start + HOUR, clock.midnight))
    }

    /** Shares the host's account, high-water clock and durable delivery checkpoint. */
    fun evaluate(
        scope: String, state: ReminderState, inputs: ReminderInputs, clock: RoutineClock,
        notificationsAllowed: Boolean, preview: Boolean, receipts: ReminderReceipts?,
        deliver: (ReminderAction) -> Boolean,
    ): RoutineEvaluation {
        val settings = state.settings
        val now = clock.now
        val runs = state.routineRuns.toMutableMap()
        val records = settings.routines.associate { rule ->
            fun result(reason: ReminderReason, next: Long? = null, count: Int = 0) =
                rule.id to ReminderRecord(now, reason, count, next)
            if (settings.paused) return@associate result(ReminderReason.PAUSED)
            if (!rule.enabled) return@associate result(ReminderReason.DISABLED)
            if (!rule.valid) return@associate result(ReminderReason.INVALID)
            if (rule.id in inputs.blockedRoutines) return@associate result(ReminderReason.UNAVAILABLE)

            val ran = runs[rule.id]?.let { it >= clock.dayStart } == true
            val needsPermission = rule.action == RoutineAction.NOTIFY && !notificationsAllowed
            val next = if (needsPermission) null else clock.next(rule, skipToday = ran)
            val previous = state.routineRecords[rule.id]
            val start = clock.due(rule)
            if (ran || start == null) {
                // Keep the actual last decision between occurrences instead of replacing it on every tick.
                val last = previous?.takeIf {
                    it.reason != ReminderReason.PERMISSION && it.reason != ReminderReason.CLOCK_ROLLBACK &&
                        it.reason != ReminderReason.WAITING
                }
                return@associate when {
                    last != null && (ran || !needsPermission) -> rule.id to last.copy(nextAt = next)
                    needsPermission -> result(ReminderReason.PERMISSION)
                    ran -> result(ReminderReason.DUPLICATE, next)
                    else -> result(ReminderReason.WAITING, next)
                }
            }
            // Data invalidations can arrive many times before a failed post is eligible for retry.
            if (previous?.reason == ReminderReason.FAILED && previous.at >= start &&
                now - previous.at < 5 * 60_000L && !needsPermission
            ) return@associate rule.id to previous
            val facts = Conditions(rule, inputs, clock)
            val match = facts.first ?: return@associate result(facts.reason, next)
            if (preview) return@associate result(facts.reason, next, 1)
            if (rule.action == RoutineAction.NOTIFY) {
                if (needsPermission) return@associate result(ReminderReason.PERMISSION)
                if (!deliver(notice(scope, rule, match, start, clock))) {
                    val retry = now + 5 * 60_000L
                    return@associate result(ReminderReason.FAILED, if (retry < minOf(start + HOUR, clock.midnight)) retry else next)
                }
                runs[rule.id] = now
                receipts?.acceptedRoutine(rule.id, now)
                result(ReminderReason.SENT, next, 1)
            } else {
                runs[rule.id] = now
                result(ReminderReason.RECORDED, next, 1)
            }
        }
        return RoutineEvaluation(records, runs)
    }
}

internal data class RoutineEvaluation(val records: Map<String, ReminderRecord>, val runs: Map<String, Long>)
