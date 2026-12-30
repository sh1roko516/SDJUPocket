package com.sh1roko.sdjupocket.automation

import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

internal object ReminderEngine {
    val DEFAULT_ZONE: ZoneId get() = SchoolCalendar.Legacy.zone
    private const val MINUTE = 60_000L
    private const val DAY = 24 * 60 * MINUTE
    private const val MAX_AGE = 2 * DAY
    private const val MAX_TIME = 253_402_300_799_999L // Last millisecond of year 9999 UTC.

    /** The host serializes evaluation and checks the current account/grants again inside deliver. */
    fun evaluate(
        owner: String,
        state: ReminderState,
        inputs: ReminderInputs,
        now: Long,
        zone: ZoneId = DEFAULT_ZONE,
        notificationsAllowed: Boolean = true,
        preview: Boolean = false,
        receipts: ReminderReceipts? = null,
        deliver: (ReminderAction) -> Boolean = { false },
    ): ReminderResult {
        val scope = reminderDigest(owner)
        val blocked = when {
            owner.isBlank() || (state.ownerScope.isNotEmpty() && state.ownerScope != scope) ->
                ReminderReason.OWNER_CHANGED
            now < state.evaluatedAt || now !in 1L..MAX_TIME -> ReminderReason.CLOCK_ROLLBACK
            else -> null
        }
        if (blocked != null) {
            val next = state.evaluatedAt.takeIf { blocked == ReminderReason.CLOCK_ROLLBACK && it > now }
            return ReminderResult(state, ReminderKind.entries.associateWith { kind ->
                val enabled = state.settings.active && state.settings.rule(kind).enabled
                ReminderRecord(now, blocked, nextAt = next.takeIf { enabled })
            }, state.settings.routines.associate { rule ->
                rule.id to ReminderRecord(now, blocked, nextAt = next.takeIf { !state.settings.paused && rule.enabled })
            })
        }

        // Both time windows are shorter than this retention period. A clock rollback cannot
        // revive a pruned occurrence because evaluatedAt is a persistent high-water mark.
        val sent = state.deliveries.filterValues { now - it.sentAt < MAX_AGE }.toMutableMap()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val todayStart = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val tomorrow = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        var power = state.power?.takeIf { now - it.measuredAt < MAX_AGE }
        val records = ReminderKind.entries.associateWith { kind ->
            val rule = state.settings.rule(kind)
            val skip = when {
                state.settings.paused -> ReminderReason.PAUSED
                !rule.enabled -> ReminderReason.DISABLED
                !rule.valid -> ReminderReason.INVALID
                else -> null
            }
            if (skip != null) {
                if (kind == ReminderKind.ELECTRICITY) power = null
                return@associateWith ReminderRecord(now, skip)
            }

            val candidates: List<Candidate>
            if (kind == ReminderKind.ELECTRICITY) {
                val reading = inputs.power ?: return@associateWith ReminderRecord(now, ReminderReason.UNAVAILABLE)
                // The trigger revision changes only with threshold/hysteresis. Editing quiet
                // hours or the quota must not replay an occurrence or discard a pending crossing.
                val source = reminderDigest(scope, reading.sourceId, rule.threshold.toString(), rule.hysteresis.toString())
                val previous = power?.takeIf { it.sourceKey == source }
                if (reading.sourceId.isBlank() || !reading.value.isFinite() || reading.value < 0 ||
                    reading.measuredAt !in 1L..now || now - reading.measuredAt >= MAX_AGE ||
                    (previous != null && reading.measuredAt < previous.measuredAt)
                ) return@associateWith ReminderRecord(now, ReminderReason.STALE)

                val cursor = updatePower(previous, source, reading, rule, state.evaluatedAt)
                power = cursor
                val crossing = cursor.pendingAt ?: return@associateWith ReminderRecord(
                    now, if (cursor.armed) ReminderReason.ARMED else ReminderReason.REARM,
                )
                candidates = listOf(Candidate(null, source, crossing, reading.measuredAt + MAX_AGE, cursor.crossings))
            } else {
                val items = (if (kind == ReminderKind.COURSE) inputs.courses else inputs.homework)
                    ?: return@associateWith ReminderRecord(now, ReminderReason.UNAVAILABLE)
                val eligible = items.filter { it.eligible && it.id.isNotBlank() && it.at in 1L..MAX_TIME }
                if (eligible.isEmpty()) return@associateWith ReminderRecord(now, ReminderReason.EMPTY)
                // Exactly 24 hours remaining is outside the homework window.
                val lead = if (kind == ReminderKind.COURSE) 15 * MINUTE else DAY - 1
                candidates = eligible.filter { it.at > now }.distinctBy { it.id to it.at }.sortedBy { it.at }
                    .map { Candidate(it, it.id, it.at - lead, it.at) }
                if (candidates.isEmpty()) return@associateWith ReminderRecord(now, ReminderReason.EXPIRED)
            }

            var remaining = rule.dailyLimit - sent.values.count { it.kind == kind && it.sentAt >= todayStart }
            var count = 0
            var reason: ReminderReason? = null
            var nextAt: Long? = null
            for (candidate in candidates) {
                val action = if (candidate.start <= now) candidate.action(scope, kind) else null
                if (action != null && action.token in sent) {
                    if (kind == ReminderKind.ELECTRICITY) power = power?.copy(pendingAt = null)
                    if (reason == null) reason = ReminderReason.DUPLICATE
                    continue
                }
                val start = maxOf(now, candidate.start)
                val limited = remaining <= 0 && start < tomorrow
                val allowedAt = rule.afterQuiet(if (limited) tomorrow else start, zone)
                if (allowedAt > now || action == null) {
                    if (allowedAt < candidate.end) nextAt = minOf(nextAt ?: allowedAt, allowedAt)
                    if (reason == null || reason == ReminderReason.DUPLICATE) {
                        reason = when {
                            action == null -> ReminderReason.WAITING
                            limited -> ReminderReason.LIMIT
                            else -> ReminderReason.QUIET
                        }
                    }
                    continue
                }
                when {
                    !notificationsAllowed -> reason = ReminderReason.PERMISSION
                    !preview && !deliver(action) -> {
                        reason = ReminderReason.FAILED
                        val retry = rule.afterQuiet(now + 5 * MINUTE, zone)
                        if (retry < candidate.end) nextAt = minOf(nextAt ?: retry, retry)
                    }
                    else -> {
                        sent[action.token] = ReminderDelivery(kind, now)
                        if (kind == ReminderKind.ELECTRICITY) power = power?.copy(pendingAt = null)
                        if (!preview) receipts?.accepted(sent, power.takeIf { kind == ReminderKind.ELECTRICITY })
                        remaining--
                        count++
                    }
                }
            }
            val outcome = when {
                count == 0 -> reason ?: ReminderReason.EMPTY
                preview -> ReminderReason.PREVIEW
                reason == ReminderReason.FAILED -> ReminderReason.PARTIAL_FAILURE
                else -> ReminderReason.SENT
            }
            ReminderRecord(now, outcome, count, nextAt)
        }
        val routines = RoutineEngine.evaluate(
            scope, state, inputs, RoutineClock(now, zone), notificationsAllowed, preview, receipts, deliver,
        )
        val updated = if (preview) state else state.copy(
            last = records, ownerScope = scope, evaluatedAt = now, deliveries = sent, power = power,
            routineRecords = routines.records, routineRuns = routines.runs,
        )
        return ReminderResult(updated, records, routines.records)
    }

    private fun updatePower(
        previous: PowerCursor?,
        source: String,
        reading: PowerReading,
        rule: ReminderRule,
        baseline: Long,
    ): PowerCursor {
        val above = reading.value > rule.threshold
        val low = reading.value < rule.threshold
        // A first low reading is not evidence of a crossing. After a crossing, only a
        // confirmed recovery can arm the next alert, even if the previous one was suppressed.
        val armed = when {
            previous == null -> above
            previous.armed -> !low
            else -> above && reading.value.toBigDecimal() >= rule.threshold.toBigDecimal() + rule.hysteresis.toBigDecimal()
        }
        val pending = when {
            !low -> null
            previous?.armed == true -> reading.measuredAt
            else -> previous?.pendingAt
        }
        // Several updates may share the same meter date. Advance only on a real edge,
        // preserving the occurrence ID across retries and a second low observation.
        val crossings = if (low && previous?.armed == true) {
            maxOf(previous.crossings, baseline) + 1L
        } else previous?.crossings ?: 0L
        return PowerCursor(source, reading.measuredAt, armed, pending, crossings)
    }

    private fun ReminderRule.afterQuiet(at: Long, zone: ZoneId): Long {
        val start = quietStart ?: return at
        val end = quietEnd ?: return at
        val local = Instant.ofEpochMilli(at).atZone(zone)
        val minute = local.hour * 60 + local.minute
        val quiet = if (start < end) minute in start until end else minute >= start || minute < end
        if (!quiet) return at
        val date = if (minute >= end) local.toLocalDate().plusDays(1) else local.toLocalDate()
        val target = date.atStartOfDay().plusMinutes(end.toLong())
        val gap = zone.rules.getTransition(target)?.takeIf { it.isGap }
        return (gap?.instant ?: ZonedDateTime.ofLocal(target, zone, local.offset).toInstant()).toEpochMilli()
    }

    private data class Candidate(
        val item: ReminderItem?,
        val id: String,
        val start: Long,
        val end: Long,
        val occurrence: Long = 0,
    ) {
        fun action(scope: String, kind: ReminderKind): ReminderAction {
            val correlation = reminderDigest(scope, kind.source, id)
            val revision = if (item == null) id else "1"
            val event = ReminderEvent(
                eventId = reminderDigest(correlation, kind.topic, start.toString(), occurrence.toString()),
                topic = kind.topic,
                schemaVersion = 1,
                ownerScope = scope,
                occurredAt = start,
                source = kind.source,
                revision = revision,
                correlationId = correlation,
            )
            return ReminderAction(kind, reminderDigest(event.eventId, revision), item, event)
        }
    }
}
