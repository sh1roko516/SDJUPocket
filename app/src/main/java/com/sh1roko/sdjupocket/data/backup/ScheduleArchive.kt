package com.sh1roko.sdjupocket.data.backup

import com.sh1roko.sdjupocket.data.local.ScheduleTimestamps
import android.content.ContentValues
import android.database.Cursor
import com.sh1roko.sdjupocket.data.local.db.values
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.SchoolScheduleFormat
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.repository.LocalSchedulesCodec

/** Mapping only. The caller owns account checks, row limits, conflict handling and the transaction. */
internal interface ScheduleArchive {
    fun readCourse(row: Cursor): CourseBackup
    fun preflight(courses: List<CourseBackup>): List<CourseBackup>
    fun preflightRules(rules: List<ScheduleRule>): List<ScheduleRule>
    fun courseValues(course: CourseBackup): ContentValues
    fun ruleValues(rule: ScheduleRule): ContentValues
}

internal class LocalScheduleArchive(private val school: SchoolScheduleFormat) : ScheduleArchive {
    override fun readCourse(row: Cursor) = CourseBackup(row.getString(0), row.getLong(1), row.getString(2))

    override fun preflight(courses: List<CourseBackup>): List<CourseBackup> {
        val latest = ScheduleTimestamps.latest()
        return courses.mapNotNull { course ->
            if (course.fetchedAt !in 1L..latest) return@mapNotNull null
            if (course.term.startsWith(LocalSchedulesCodec.PREFIX)) {
                return@mapNotNull localCourse(course, latest)
            }
            course.takeIf { school.acceptsBackup(AcademicTerm.parseKey(it.term), it.payload) }
        }
    }

    override fun preflightRules(rules: List<ScheduleRule>): List<ScheduleRule> {
        val latest = ScheduleTimestamps.latest()
        return rules.filter { it.updatedAt in 1L..latest }
    }

    private fun localCourse(course: CourseBackup, latest: Long): CourseBackup? {
        val term = AcademicTerm.parseKey(course.term.removePrefix(LocalSchedulesCodec.PREFIX)) ?: return null
        return try {
            val data = LocalSchedulesCodec.decode(term, course.payload)
            if (listOfNotNull(data.manual, data.ics).any { table -> table.rules.any { it.updatedAt > latest } }) {
                return null
            }
            // Restore only the normalized fields understood by this version.
            course.copy(payload = LocalSchedulesCodec.encode(term, data))
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    override fun courseValues(course: CourseBackup) = ContentValues().apply {
        put("term", course.term)
        put("fetchedAt", course.fetchedAt)
        put("payloadJson", course.payload)
    }

    override fun ruleValues(rule: ScheduleRule) = rule.values()
}
