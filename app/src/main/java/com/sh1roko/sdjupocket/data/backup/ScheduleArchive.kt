package com.sh1roko.sdjupocket.data.backup

import android.content.ContentValues
import com.sh1roko.sdjupocket.data.local.SchoolTimestamps
import com.sh1roko.sdjupocket.data.local.db.AppDatabase.CourseCacheRow
import com.sh1roko.sdjupocket.data.local.db.values
import com.sh1roko.sdjupocket.data.model.SchedulePayload
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.data.model.SchoolScheduleFormat
import com.sh1roko.sdjupocket.data.repository.LocalSchedulesCodec
import com.sh1roko.sdjupocket.school.SchoolId

// Canonical term keys must never fall back to SDJU's pre-semester payload reader.
private val termKey = Regex("""[0-9]{4}-[0-9]{4}-[0-9]+""")

/** Mapping only. The caller owns account checks, row limits, conflict handling and the transaction. */
internal interface ScheduleArchive {
    val school: SchoolId
    fun readCourse(row: CourseCacheRow): CourseBackup
    fun forExport(course: CourseBackup): CourseBackup
    fun preflight(courses: List<CourseBackup>): List<CourseBackup>
    fun preflightRules(rules: List<ScheduleRule>): List<ScheduleRule>
    fun courseValues(course: CourseBackup): ContentValues
    fun ruleValues(rule: ScheduleRule): ContentValues
}

internal class LocalScheduleArchive(
    override val school: SchoolId,
    private val format: SchoolScheduleFormat,
    private val calendar: SchoolCalendar = SchoolCalendar.Legacy,
) : ScheduleArchive {
    override fun readCourse(row: CourseCacheRow): CourseBackup {
        require(row.owner.school == school)
        return CourseBackup(row.term, row.fetchedAt, row.payloadJson)
    }

    override fun forExport(course: CourseBackup): CourseBackup {
        // Short strings fit even at three UTF-8 bytes per UTF-16 unit. Local records have
        // always had a size limit and cannot be interpreted as school documents.
        if (course.payload.length <= SchedulePayload.MAX_BYTES / 3 || SchedulePayload.fits(course.payload)) return course
        val term = calendar.parseKey(course.term)
            ?: throw BackupFailure("旧课表超过单项备份上限，原始数据仍保留在本机")
        val compacted = try {
            format.compactLegacy(term, course.payload)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (compacted == null || !SchedulePayload.fits(compacted)) {
            throw BackupFailure("${term.fullLabel}课表过大且无法完整导出，请刷新该学期后重试")
        }
        return course.copy(payload = compacted, compacted = true)
    }

    override fun preflight(courses: List<CourseBackup>): List<CourseBackup> {
        val latest = SchoolTimestamps.latest()
        return courses.mapNotNull { course ->
            if (course.fetchedAt !in 1L..latest) return@mapNotNull null
            if (course.term.startsWith(LocalSchedulesCodec.PREFIX)) {
                return@mapNotNull localCourse(course, latest)
            }
            val term = calendar.parseKey(course.term)
            if (term == null && (school != SchoolId.Sdju || termKey.matches(course.term))) return@mapNotNull null
            course.takeIf { format.acceptsBackup(term, it.payload) }
        }
    }

    override fun preflightRules(rules: List<ScheduleRule>): List<ScheduleRule> {
        val latest = SchoolTimestamps.latest()
        return rules.filter { it.updatedAt in 1L..latest }.onEach { rule ->
            try {
                rule.validate(calendar)
            } catch (_: IllegalArgumentException) {
                throw BackupFailure("备份中的课表规则与当前校区的时段不兼容，未恢复任何数据")
            }
        }
    }

    private fun localCourse(course: CourseBackup, latest: Long): CourseBackup? {
        val term = calendar.parseKey(course.term.removePrefix(LocalSchedulesCodec.PREFIX)) ?: return null
        return try {
            val data = LocalSchedulesCodec.decode(term, course.payload, calendar)
            if (listOfNotNull(data.manual, data.ics).any { table -> table.rules.any { it.updatedAt > latest } }) {
                return null
            }
            // Restore only the normalized fields understood by this version.
            course.copy(payload = LocalSchedulesCodec.encode(term, data, calendar))
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    override fun courseValues(course: CourseBackup) = ContentValues().apply {
        put("term", course.term)
        put("fetchedAt", course.fetchedAt)
        put("payloadJson", course.payload)
    }

    override fun ruleValues(rule: ScheduleRule) = rule.values(calendar.slots.size)
}
