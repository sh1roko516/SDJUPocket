package com.sh1roko.sdjupocket.automation

import com.sh1roko.sdjupocket.contracts.study.StudyAssignment
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.ScheduleProjection
import com.sh1roko.sdjupocket.data.model.ScheduleWindow
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.school.SchoolSources
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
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
    sources: Set<ReminderKind>,
    zone: ZoneId,
): ReminderInputs {
    if (sources.isEmpty() || owner.isBlank() || now <= 0L) return ReminderInputs()
    fun enabled(kind: ReminderKind) = kind in sources && modules.enabled(kind.sourceModule)
    val session = ServiceLocator.sessionStore
    fun current() = session.generation == generation && session.isLoggedIn && session.loginName == owner &&
        school.current() && ServiceLocator.modules.current === modules
    currentCoroutineContext().ensureActive()
    if (!current()) return ReminderInputs()

    val courses = if (enabled(ReminderKind.COURSE)) readLocal {
        val host = ServiceLocator.schedule
        if (host.visit.key !== school) return@readLocal null
        courseSnapshot(now, host.localWindow(campusDate(now, zone)), school.source.id)
    } else null
    val room = if (enabled(ReminderKind.ELECTRICITY) && current()) {
        readLocal { ServiceLocator.readElectricityRoom().takeIf(String::isNotBlank) }
    } else null
    val power = if (room != null) readLocal {
        val reading = ServiceLocator.electricity.read { latest(room, campusDate(now, zone)) }
        powerReading(room, reading, zone)
    } else null
    val homework = if (enabled(ReminderKind.HOMEWORK) && current()) {
        readLocal {
            ServiceLocator.study.read {
                deadlines(now)?.map { ReminderItem(it.key, it.deadline) }
            }
        }
    } else null

    currentCoroutineContext().ensureActive()
    if (!current()) return ReminderInputs()
    return ReminderInputs(
        courses?.items, homework, power?.takeIf { it.sourceId == ServiceLocator.electricityRoom }, courses?.days,
    )
}

private fun campusDate(now: Long, zone: ZoneId) = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

/** A malformed source is unavailable. Independent modules can still supply valid items. */
private inline fun <T> readLocal(block: () -> T?): T? = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

/** Each layer ages independently. A duplicate must keep the first valid source's reminder identity. */
private fun ScheduleProjection.reminderEntries(date: LocalDate, now: Long): List<ScheduleEntry>? {
    fun valid(layer: ScheduleProjection) = layer.updatedAt in 1L..now &&
        (layer.origin != ScheduleOrigin.SCHOOL || now - layer.updatedAt < 7 * DAY_MS)

    val merged = rules.merged ?: return if (valid(this)) entriesOn(date) else null
    val active = merged.layers.filter(::valid).map { it.origin }
    if (active.isEmpty()) return null
    return merged.mergedOn(date).mapNotNull { lesson ->
        lesson.originals.entries.firstOrNull { it.key in active }?.value
    }.sortedBy { it.startTime }
}

internal fun courseReminders(
    now: Long, window: ScheduleWindow, school: SchoolId = SchoolId.Sdju,
): List<ReminderItem>? = courseSnapshot(now, window, school)?.items

internal data class CourseSnapshot(val items: List<ReminderItem>, val days: Set<LocalDate>)

internal fun courseSnapshot(now: Long, window: ScheduleWindow, school: SchoolId): CourseSnapshot? {
    val available = mutableSetOf<LocalDate>()
    val zone = window.schoolCalendar.zone
    val today = campusDate(now, zone)
    val days = listOf(today, today.plusDays(1)).mapNotNull { date ->
        val entries = window[date]?.reminderEntries(date, now) ?: return@mapNotNull null
        available.add(date)
        entries.mapNotNull lesson@{ entry ->
            val start = try {
                LocalTime.parse(entry.startTime)
            } catch (_: DateTimeParseException) {
                return@lesson null
            }
            val at = date.atTime(start).atZone(zone).toInstant().toEpochMilli()
            // Renaming a lesson or correcting its room should not create a second occurrence.
            val id = entry.customId?.let { reminderDigest("custom", it) }
                ?: reminderDigest("lesson", entry.originalName)
            // Preserve the original school's sent tokens across upgrades.
            ReminderItem(
                if (school == SchoolId.Sdju) id else reminderDigest("school", school.value, id),
                at, firstSlot = entry.slot == 1,
            )
        }
    }
    return if (days.isEmpty()) null else CourseSnapshot(days.flatten().distinct(), available)
}

/** The meter stores a reading day, not a refresh timestamp. The engine enforces the 48h limit. */
internal fun powerReading(
    room: String, reading: ElecReading?, zone: ZoneId = ReminderEngine.DEFAULT_ZONE,
): PowerReading? {
    if (room.isBlank() || reading == null || reading.roomId != room) return null
    val value = reading.balance?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
    val date = readLocal { LocalDate.parse(reading.date) } ?: return null
    val at = date.atStartOfDay(zone).toInstant().toEpochMilli()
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
