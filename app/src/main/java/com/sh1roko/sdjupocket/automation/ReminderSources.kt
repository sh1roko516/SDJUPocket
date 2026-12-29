package com.sh1roko.sdjupocket.automation

import com.sh1roko.sdjupocket.contracts.study.StudyAssignment
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.ScheduleWindow
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.school.SchoolSources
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
    // A disabled destination (e.g. the week view) does not retire its data source.
    return modules.enabled(kind.sourceModule)
}

/** Called on IO. Preview and delivery share strictly read-only, account-scoped queries. */
internal suspend fun reminderInputs(
    owner: String,
    generation: Long,
    school: SchoolSources.Visit<*>,
    modules: ModuleSnapshot,
    now: Long,
    settings: ReminderSettings,
): ReminderInputs {
    if (!settings.active || owner.isBlank() || now <= 0L) return ReminderInputs()
    val session = ServiceLocator.sessionStore
    fun current() = session.generation == generation && session.isLoggedIn && session.loginName == owner &&
        school.current() && ServiceLocator.modules.current === modules
    currentCoroutineContext().ensureActive()
    if (!current()) return ReminderInputs()

    // A learning-only rule does not need a local SQLite account or an initialized network client.
    val accountId by lazy { readLocal { ServiceLocator.appDatabase.findAccount(owner)?.id } }
    val courses = if (settings.shouldRead(ReminderKind.COURSE, modules)) readLocal {
        val host = ServiceLocator.schedule
        if (host.visit.key !== school) return@readLocal null
        courseReminders(now, host.localWindow(campusDate(now)), school.source.id)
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
        readLocal {
            ServiceLocator.study.read {
                deadlines(now)?.map { ReminderItem(it.key, it.deadline) }
            }
        }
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
    now: Long, window: ScheduleWindow, school: SchoolId = SchoolId.Sdju,
): List<ReminderItem>? {
    val today = campusDate(now)
    val days = listOf(today, today.plusDays(1)).mapNotNull { date ->
        val projection = window[date] ?: return@mapNotNull null
        if (projection.updatedAt !in 1L..now) return@mapNotNull null
        if (projection.origin == ScheduleOrigin.SCHOOL && now - projection.updatedAt >= 7 * DAY_MS) return@mapNotNull null
        projection.entriesOn(date).mapNotNull lesson@{ entry ->
            val start = try {
                LocalTime.parse(entry.startTime)
            } catch (_: DateTimeParseException) {
                return@lesson null
            }
            val at = date.atTime(start).atZone(ReminderEngine.DEFAULT_ZONE).toInstant().toEpochMilli()
            // Renaming a lesson or correcting its room should not create a second occurrence.
            val id = entry.customId?.let { reminderDigest("custom", it) }
                ?: reminderDigest("lesson", entry.originalName)
            // Preserve the original school's sent tokens across upgrades.
            ReminderItem(if (school == SchoolId.Sdju) id else reminderDigest("school", school.value, id), at)
        }
    }
    return if (days.isEmpty()) null else days.flatten().distinct()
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
