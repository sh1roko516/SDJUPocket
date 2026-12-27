package com.sh1roko.sdjupocket.automation

import com.sh1roko.sdjupocket.data.local.db.AppDatabase.CourseCacheRow
import com.sh1roko.sdjupocket.data.local.db.scheduleRules
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleRules
import com.sh1roko.sdjupocket.data.remote.jwgl.ScheduleParser
import com.sh1roko.sdjupocket.data.remote.study.StudyAssignment
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeParseException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

private const val DAY_MS = 86_400_000L

internal fun ReminderSettings.shouldRead(kind: ReminderKind, modules: ModuleSnapshot): Boolean {
    val rule = rule(kind)
    if (paused || !rule.enabled || !rule.valid) return false
    return when (kind) {
        ReminderKind.COURSE -> modules.enabled(Builtin.ScheduleData) && modules.enabled(Builtin.ScheduleView)
        ReminderKind.HOMEWORK -> modules.enabled(Builtin.Study)
        ReminderKind.ELECTRICITY -> modules.enabled(Builtin.Electricity)
    }
}

/** Called on IO. Preview and delivery share strictly read-only, account-scoped queries. */
internal suspend fun reminderInputs(
    owner: String,
    generation: Long,
    modules: ModuleSnapshot,
    now: Long,
    settings: ReminderSettings,
): ReminderInputs {
    if (!settings.active || owner.isBlank() || now <= 0L) return ReminderInputs()
    val session = ServiceLocator.sessionStore
    fun current() = session.generation == generation && session.isLoggedIn && session.loginName == owner &&
        ServiceLocator.modules.current === modules
    currentCoroutineContext().ensureActive()
    if (!current()) return ReminderInputs()

    // A learning-only rule does not need a local SQLite account or an initialized network client.
    val accountId by lazy { readLocal { ServiceLocator.appDatabase.findAccount(owner)?.id } }
    val courses = if (settings.shouldRead(ReminderKind.COURSE, modules)) readLocal {
        val id = accountId ?: return@readLocal null
        val db = ServiceLocator.appDatabase
        courseReminders(now, id, db.scheduleRules(id)) { term -> db.loadCourseCache(id, term.key) }
    } else null
    val room = if (settings.shouldRead(ReminderKind.ELECTRICITY, modules) && current()) {
        readLocal { ServiceLocator.readElectricityRoom().takeIf(String::isNotBlank) }
    } else null
    val power = if (room != null) readLocal {
        val id = accountId ?: return@readLocal null
        val reading = ServiceLocator.appDatabase.latestElecReading(id, room, campusDate(now).toString())
        powerReading(room, reading)
    } else null
    val homework = if (settings.shouldRead(ReminderKind.HOMEWORK, modules) && current()) {
        readLocal { session.studyReminders?.let { studyReminders(owner, it, now) } }
    } else null

    currentCoroutineContext().ensureActive()
    if (!current()) return ReminderInputs()
    return ReminderInputs(courses, homework, power?.takeIf { it.sourceId == ServiceLocator.electricityRoom })
}

private fun campusDate(now: Long) = Instant.ofEpochMilli(now).atZone(ReminderEngine.DEFAULT_ZONE).toLocalDate()

/** A malformed source is unavailable. Independent modules can still supply valid items. */
private inline fun <T> readLocal(block: () -> T?): T? = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

internal fun courseReminders(
    now: Long,
    accountId: Long,
    rules: List<ScheduleRule>,
    load: (AcademicTerm) -> CourseCacheRow?,
): List<ReminderItem>? {
    val today = campusDate(now)
    // At a semester boundary tomorrow may need a different response and a different ruleset.
    val days = listOf(today, today.plusDays(1)).groupBy { AcademicTerm.current(it) }
    val terms = days.mapNotNull { (term, dates) ->
        val cache = load(term) ?: return@mapNotNull null
        if (cache.accountId != accountId || cache.term != term.key || cache.fetchedAt !in 1L..now ||
            now - cache.fetchedAt >= 7 * DAY_MS) return@mapNotNull null
        val index = readLocal { ScheduleParser.cachedIndex(accountId, cache.payloadJson, term) } ?: return@mapNotNull null
        val projection = ScheduleRules(rules, index.semester)
        dates.flatMap { date ->
            projection.entriesOn(index, date).mapNotNull lesson@{ entry ->
                val start = try {
                    LocalTime.parse(entry.startTime)
                } catch (_: DateTimeParseException) {
                    return@lesson null
                }
                val at = date.atTime(start).atZone(ReminderEngine.DEFAULT_ZONE).toInstant().toEpochMilli()
                // Renaming a lesson or correcting its room should not create a second occurrence.
                val id = entry.customId?.let { reminderDigest("custom", it) }
                    ?: reminderDigest("lesson", entry.originalName)
                ReminderItem(id, at)
            }
        }
    }
    return if (terms.isEmpty()) null else terms.flatten().distinct()
}

/** The meter stores a reading day, not a refresh timestamp. The engine enforces the 48h limit. */
internal fun powerReading(room: String, reading: ElecReading?): PowerReading? {
    if (room.isBlank() || reading == null || reading.roomId != room) return null
    val value = reading.balance?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
    val date = readLocal { LocalDate.parse(reading.date) } ?: return null
    val at = date.atStartOfDay(ReminderEngine.DEFAULT_ZONE).toInstant().toEpochMilli()
    return PowerReading(value, at, room)
}

/** Only save confirmed assignments that could enter the 24h window before this snapshot expires. */
internal fun encodeStudyReminders(owner: String, assignments: List<StudyAssignment>, fetchedAt: Long): String {
    val rows = JSONArray()
    for (assignment in assignments) {
        val id = assignment.reminderId?.takeIf(String::isNotBlank) ?: continue
        val deadline = assignment.deadline.toEpochMilli()
        if (assignment.approximateDeadline || deadline <= fetchedAt || deadline - fetchedAt >= 2 * DAY_MS) continue
        rows.put(JSONArray().put(reminderDigest(owner, id)).put(deadline))
    }
    return JSONObject().put("owner", reminderDigest(owner)).put("at", fetchedAt).put("items", rows).toString()
}

private val studyId = Regex("[0-9a-f]{64}")

internal fun studyReminders(owner: String, raw: String, now: Long): List<ReminderItem>? = readLocal {
    val snapshot = JSONObject(raw)
    val fetchedAt = snapshot.getLong("at")
    if (owner.isBlank() || snapshot.getString("owner") != reminderDigest(owner) ||
        fetchedAt !in 1L..now || now - fetchedAt >= DAY_MS) return@readLocal null
    val rows = snapshot.getJSONArray("items")
    List(rows.length()) { index ->
        val row = rows.getJSONArray(index)
        val id = row.getString(0)
        val deadline = row.getLong(1)
        require(studyId.matches(id) && deadline > fetchedAt && deadline - fetchedAt < 2 * DAY_MS)
        ReminderItem(id, deadline)
    }.distinct()
}
