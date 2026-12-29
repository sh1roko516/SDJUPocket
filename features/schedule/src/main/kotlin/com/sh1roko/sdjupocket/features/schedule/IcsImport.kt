package com.sh1roko.sdjupocket.features.schedule

import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

data class ImportedLesson(
    val date: LocalDate,
    val name: String,
    val place: String,
    val start: LocalTime,
    val end: LocalTime,
)

/** Skips count events with no usable occurrence. Duplicates count individual lessons. */
data class IcsPreview(val lessons: List<ImportedLesson>, val skipped: Int, val duplicates: Int)

/** Offline subset for timed lessons. A failed or empty preview must never replace a schedule. */
object IcsImport {
    private const val INVALID = "日历格式不完整，请重新导出 ICS 文件"
    private const val TOO_LARGE = "日历内容过多，请只导出所选学期的课程"
    private val dateTime = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmm[ss]", Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT)
    private val days = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")
    private val keys = setOf("FREQ", "INTERVAL", "COUNT", "UNTIL", "BYDAY", "WKST")

    fun parse(text: String, semester: Semester, calendar: SchoolCalendar = SchoolCalendar.Legacy): IcsPreview {
        require(text.length <= 1024 * 1024) { TOO_LARGE }
        val events = readCalendar(text)
        // A detached exception or cancellation could otherwise resurrect the master's old time.
        val disabled = events.filter { it.disabled }.mapNotNullTo(hashSetOf()) { it.uid }
        val lessons = linkedSetOf<ImportedLesson>()
        var skipped = 0
        var duplicates = 0
        var candidates = 0
        var characters = 0
        for (event in events) {
            val expansion = try {
                if (event.disabled || event.uid in disabled) null else expand(event, semester, calendar.zone)
            } catch (_: DateTimeException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
            candidates += expansion?.candidates ?: 0
            require(candidates <= 16_384) { TOO_LARGE }
            if (expansion == null || expansion.lessons.isEmpty()) {
                skipped++
                continue
            }
            for (lesson in expansion.lessons) {
                if (lessons.add(lesson)) {
                    characters += lesson.name.length + lesson.place.length
                    require(lessons.size <= 4_096 && characters <= 160_000) { TOO_LARGE }
                } else duplicates++
            }
        }
        require(lessons.isNotEmpty()) { "所选学期内没有可导入的课程，请检查学期和日历中的起止时间及重复规则" }
        val sorted = lessons.sortedWith(compareBy({ it.date }, { it.start }, { it.end }, { it.name }, { it.place }))
        return IcsPreview(sorted, skipped, duplicates)
    }

    private class Event {
        val fields = mutableMapOf<String, Property>()
        val exclusions = mutableListOf<Property>()
        var invalid = false
        val uid get() = fields["UID"]?.value?.trim()?.ifEmpty { null }
        val disabled get() = "RECURRENCE-ID" in fields || fields["STATUS"]?.value?.trim().equals("CANCELLED", true)

        fun add(line: String) {
            val key = line.substringBefore(':').substringBefore(';').uppercase()
            require(key.isNotBlank() && key == key.trim() && ':' in line)
            when (key) {
                "UID", "SUMMARY", "LOCATION", "DTSTART", "DTEND", "DURATION", "RRULE", "STATUS",
                "RECURRENCE-ID", "EXDATE" -> {
                    val property = parseProperty(line)
                    if (key == "EXDATE") {
                        require(exclusions.size < 512)
                        exclusions.add(property)
                    } else require(fields.put(key, property) == null)
                }
                "RDATE", "EXRULE" -> invalid = true
            }
        }
    }

    private fun unfold(text: String) = sequence {
        val line = StringBuilder()
        for (raw in text.removePrefix("\uFEFF").lineSequence()) {
            if (raw.startsWith(' ') || raw.startsWith('\t')) {
                line.append(raw, 1, raw.length)
            } else {
                if (line.isNotBlank()) yield(line.toString())
                line.clear().append(raw)
            }
        }
        if (line.isNotBlank()) yield(line.toString())
    }

    private fun readCalendar(text: String): List<Event> {
        val events = mutableListOf<Event>()
        val stack = mutableListOf<String>()
        var complete = false
        for (line in unfold(text)) {
            require(!complete) { INVALID }
            when {
                line.startsWith("BEGIN:", true) -> {
                    val component = line.substringAfter(':').trim().uppercase()
                    require(component.isNotEmpty() && stack.size < 8) { INVALID }
                    require((component == "VCALENDAR") == stack.isEmpty()) { INVALID }
                    if (component == "VEVENT") {
                        require(stack.size == 1) { INVALID }
                        require(events.size < 2_048) { TOO_LARGE }
                        events.add(Event())
                    }
                    stack.add(component)
                }
                line.startsWith("END:", true) -> {
                    require(stack.isNotEmpty() && stack.removeAt(stack.lastIndex)
                        .equals(line.substringAfter(':').trim(), true)) { INVALID }
                    complete = stack.isEmpty()
                }
                stack.isEmpty() -> throw IllegalArgumentException(INVALID)
                stack.last() == "VEVENT" -> try {
                    events.last().add(line)
                } catch (_: IllegalArgumentException) {
                    events.last().invalid = true
                }
                stack.size == 1 && line.startsWith("METHOD:", true) ->
                    require(!line.substringAfter(':').trim().equals("CANCEL", true)) { INVALID }
            }
        }
        require(complete) { INVALID }
        return events
    }

    private data class Property(val value: String, val parameters: Map<String, String>) {
        fun time(zone: ZoneId, raw: String = value): ZonedDateTime {
            require(parameters.getOrDefault("VALUE", "DATE-TIME").equals("DATE-TIME", true))
            return parseTime(raw, parameters["TZID"], zone)
        }

        fun label(): String {
            val chars = value.iterator()
            val text = buildString {
                while (chars.hasNext()) {
                    val c = chars.nextChar()
                    when {
                        c == '\\' -> {
                            require(chars.hasNext())
                            when (val escaped = chars.nextChar()) {
                                'N', 'n' -> append(' ')
                                ',', ';', '\\', ':' -> append(escaped)
                                else -> throw IllegalArgumentException()
                            }
                        }
                        c == '\t' -> append(' ')
                        !c.isISOControl() -> append(c)
                    }
                }
            }.trim()
            require(text.length <= 512)
            return text
        }
    }

    // Colons and semicolons inside quoted parameters (e.g. ALTREP) do not end the header.
    private fun parseProperty(line: String): Property {
        require(line.length <= 16_384)
        val parameters = mutableMapOf<String, String>()
        var quoted = false
        var start = 0
        for ((i, c) in line.withIndex()) {
            if (c == '"') quoted = !quoted
            if (quoted || (c != ';' && c != ':')) continue
            if (start > 0) {
                val parameter = line.substring(start, i)
                val key = parameter.substringBefore('=').uppercase()
                val value = parameter.substringAfter('=', "").removeSurrounding("\"")
                require(key != "ENCODING" && value.isNotBlank() && parameters.put(key, value) == null)
            }
            if (c == ':') return Property(line.substring(i + 1), parameters)
            start = i + 1
        }
        throw IllegalArgumentException()
    }

    private fun parseTime(raw: String, tzid: String?, fallback: ZoneId): ZonedDateTime {
        val value = raw.trim().uppercase()
        val zone = when {
            value.endsWith('Z') -> ZoneOffset.UTC.also { require(tzid == null) }
            tzid != null -> ZoneId.of(tzid)
            else -> fallback
        }
        val timestamp = value.removeSuffix("Z")
        require(timestamp.length == 13 || timestamp.length == 15)
        val local = LocalDateTime.parse(timestamp, dateTime)
        return local.atZone(zone).also { require(it.toLocalDateTime() == local) }
    }

    private fun date(raw: String) = LocalDate.parse(raw, DateTimeFormatter.BASIC_ISO_DATE)

    private class Expansion(val candidates: Int, val lessons: List<ImportedLesson>)

    private fun expand(event: Event, semester: Semester, campusTimeZone: ZoneId): Expansion {
        require(!event.invalid)
        val fields = event.fields
        val name = requireNotNull(fields["SUMMARY"]).label()
        require(name.isNotEmpty())
        val place = fields["LOCATION"]?.label().orEmpty()
        val start = requireNotNull(fields["DTSTART"]).time(campusTimeZone)
        val duration = fields["DURATION"]?.let {
            require("DTEND" !in fields)
            Duration.parse(it.value)
        } ?: Duration.between(start, requireNotNull(fields["DTEND"]).time(start.zone))
        require(duration in Duration.ofMinutes(1)..Duration.ofMinutes(1439))
        require(duration.nano == 0 && duration.seconds % 60 == 0L && start.second == 0)
        val excludedDates = hashSetOf<LocalDate>()
        val excludedTimes = hashSetOf<Instant>()
        for (property in event.exclusions) {
            for (raw in property.value.splitToSequence(',')) {
                val value = raw.trim()
                if (value.length == 8 && property.parameters.getOrDefault("VALUE", "DATE").equals("DATE", true)) {
                    excludedDates.add(date(value))
                } else excludedTimes.add(property.time(start.zone, value).toInstant())
            }
        }
        val starts = fields["RRULE"]?.let { weekly(it.value, start, semester, campusTimeZone) } ?: listOf(start)
        val lessons = starts.mapNotNull { time ->
            if (time.toLocalDate() in excludedDates || time.toInstant() in excludedTimes) return@mapNotNull null
            val local = time.withZoneSameInstant(campusTimeZone)
            val date = local.toLocalDate()
            if (semester.weekOf(date) !in 1..semester.teachingWeeks) return@mapNotNull null
            val end = local.plus(duration)
            if (end.toLocalDate() != date || end.toLocalTime() <= local.toLocalTime()) return@mapNotNull null
            ImportedLesson(date, name, place, local.toLocalTime(), end.toLocalTime())
        }
        return Expansion(starts.size, lessons)
    }

    private fun weekly(value: String, start: ZonedDateTime, semester: Semester, campusTimeZone: ZoneId): List<ZonedDateTime> {
        val rules = mutableMapOf<String, String>()
        for (part in value.trim().uppercase().split(';')) {
            val key = part.substringBefore('=')
            val argument = part.substringAfter('=', "")
            require(key in keys && argument.isNotEmpty() && rules.put(key, argument) == null)
        }
        require(rules["FREQ"] == "WEEKLY" && !("COUNT" in rules && "UNTIL" in rules))
        val interval = rules["INTERVAL"]?.toInt() ?: 1
        val count = rules["COUNT"]?.toInt() ?: Int.MAX_VALUE
        require(interval > 0 && count > 0)
        val until = rules["UNTIL"]?.let {
            if (it.length == 8) date(it).atTime(LocalTime.MAX).atZone(start.zone)
            else parseTime(it, null, start.zone)
        }
        val weekStart = days.indexOf(rules["WKST"] ?: "MO")
        require(weekStart >= 0)
        fun offset(day: String): Int {
            val index = days.indexOf(day)
            require(index >= 0)
            return (index - weekStart + 7) % 7
        }
        val firstDay = days[start.dayOfWeek.value - 1]
        val offsets = (rules["BYDAY"] ?: firstDay).split(',').map(::offset).distinct().sorted()
        val firstIndex = offsets.indexOf(offset(firstDay))
        require(firstIndex >= 0)
        val anchor = start.toLocalDate().minusDays(offset(firstDay).toLong())
        val from = semester.firstMonday.atStartOfDay(campusTimeZone).withZoneSameInstant(start.zone)
        val to = semester.mondayOf(semester.teachingWeeks + 1).atStartOfDay(campusTimeZone).withZoneSameInstant(start.zone)
        // Jump to the first relevant cycle. EXDATE consumes COUNT, a missing wall time does not.
        var cycle = ChronoUnit.WEEKS.between(anchor, from.toLocalDate()).coerceAtLeast(0L) / interval
        var gaps = 0
        if ("COUNT" in rules && cycle > 0) {
            gaps = earlierGaps(start, anchor.plusWeeks(cycle * interval)) { date ->
                val days = ChronoUnit.DAYS.between(anchor, date)
                days / 7 % interval == 0L && (days % 7).toInt() in offsets
            }
        }
        val times = mutableListOf<ZonedDateTime>()
        while (true) {
            val week = anchor.plusWeeks(cycle * interval)
            if (week > to.toLocalDate()) return times
            for ((index, day) in offsets.withIndex()) {
                val ordinal = cycle * offsets.size + index - firstIndex - gaps
                if (ordinal < 0) continue
                if (ordinal >= count) return times
                val local = week.plusDays(day.toLong()).atTime(start.toLocalTime())
                val time = local.atZone(start.zone)
                if (time.toLocalDateTime() != local) {
                    gaps++
                    continue
                }
                if (time >= to || (until != null && time.isAfter(until))) return times
                if (time >= from) times.add(time)
            }
            cycle++
        }
    }

    // Scan transitions, never every date since DTSTART. Skip unsupported historical ranges
    // rather than silently returning an incorrect ordinal for an unusually distant semester.
    private fun earlierGaps(start: ZonedDateTime, before: LocalDate, scheduled: (LocalDate) -> Boolean): Int {
        val rules = start.zone.rules
        var cursor = start.toInstant()
        var gaps = 0
        var transitions = 0
        while (true) {
            val change = rules.nextTransition(cursor) ?: return gaps
            var date = change.dateTimeBefore.toLocalDate()
            if (date >= before) return gaps
            require(++transitions <= 512)
            cursor = change.instant
            if (!change.isGap) continue
            while (date < before && date <= change.dateTimeAfter.toLocalDate()) {
                val time = date.atTime(start.toLocalTime())
                if (time >= change.dateTimeBefore && time < change.dateTimeAfter && scheduled(date)) gaps++
                date = date.plusDays(1)
            }
        }
    }
}
