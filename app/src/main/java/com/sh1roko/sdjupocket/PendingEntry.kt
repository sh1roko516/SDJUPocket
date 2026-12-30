package com.sh1roko.sdjupocket

import com.sh1roko.sdjupocket.automation.ReminderKind
import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.di.ServiceLocator
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException

/** Keep the calendar date chosen at receipt while unlocking or finishing an edit. */
internal data class PendingEntry(val target: EntryTarget, val date: LocalDate?) {
    companion object {
        fun received(target: EntryTarget?, today: LocalDate): PendingEntry? = when (target) {
            null -> null
            EntryTarget.Schedule -> PendingEntry(target, today)
            EntryTarget.Tomorrow -> PendingEntry(target, today.plusDays(1))
            EntryTarget.Homework, EntryTarget.Power -> PendingEntry(target, null)
        }

        fun restored(name: String?, date: String?): PendingEntry? {
            val target = EntryTarget.entries.firstOrNull { it.name == name } ?: return null
            if (target == EntryTarget.Homework || target == EntryTarget.Power) return PendingEntry(target, null)
            val day = try {
                LocalDate.parse(date ?: return null)
            } catch (_: DateTimeParseException) {
                return null
            }
            return PendingEntry(target, day)
        }
    }
}

/** Resolve at navigation time. Only older callers without an absolute date use the relative target. */
internal fun scheduleEntryDate(
    request: EntryTarget,
    entryDate: LocalDate?,
    today: LocalDate = LocalDate.now(ServiceLocator.schoolCalendar.zone),
): LocalDate {
    val tomorrow = today.plusDays(1)
    return if (entryDate == tomorrow || (entryDate == null && request == EntryTarget.Tomorrow)) tomorrow else today
}

internal fun reminderEntryTarget(
    kind: String?, at: Long, today: LocalDate, zone: ZoneId = SchoolCalendar.Legacy.zone,
): EntryTarget? = when (kind) {
    ReminderKind.COURSE.name -> {
        val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        if (day == today.plusDays(1)) EntryTarget.Tomorrow else EntryTarget.Schedule
    }
    ReminderKind.HOMEWORK.name -> EntryTarget.Homework
    ReminderKind.ELECTRICITY.name -> EntryTarget.Power
    else -> null
}
