package com.sh1roko.sdjupocket.data.backup

import android.content.ContentValues
import android.database.Cursor
import com.sh1roko.sdjupocket.data.local.db.values
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.JwglException
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.remote.jwgl.ScheduleParser
import com.sh1roko.sdjupocket.data.repository.LocalSchedulesCodec
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/** Mapping only. The caller owns account checks, row limits, conflict handling and the transaction. */
internal interface ScheduleArchive {
    fun readCourse(row: Cursor): CourseBackup
    fun preflight(courses: List<CourseBackup>): List<CourseBackup>
    fun courseValues(course: CourseBackup): ContentValues
    fun ruleValues(rule: ScheduleRule): ContentValues
}

internal object LocalScheduleArchive : ScheduleArchive {
    override fun readCourse(row: Cursor) = CourseBackup(row.getString(0), row.getLong(1), row.getString(2))

    override fun preflight(courses: List<CourseBackup>): List<CourseBackup> {
        // Allow device clock drift without letting a far-future revision win every subsequent merge.
        val latest = System.currentTimeMillis() + TimeUnit.DAYS.toMillis(1)
        return courses.mapNotNull { course ->
            if (course.term.startsWith(LocalSchedulesCodec.PREFIX)) {
                return@mapNotNull localCourse(course, latest)
            }
            val json = JSONObject(course.payload)
            for (key in json.keys()) {
                val items = json.optJSONArray(key) ?: continue
                for (i in 0 until items.length()) {
                    val week = items.optJSONObject(i)?.optInt("weekIndex", 0) ?: continue
                    require(week in 0..60)
                }
            }
            // Keep older opaque keys for compatibility. Never let a newer but unreadable
            // term replace a usable local schedule. Reuse this JSON before taking the DB lock.
            val term = AcademicTerm.parseKey(course.term) ?: return@mapNotNull course
            try {
                ScheduleParser.parse(json, term)
                course
            } catch (_: JwglException) {
                null
            }
        }
    }

    private fun localCourse(course: CourseBackup, latest: Long): CourseBackup? {
        if (course.fetchedAt !in 1L..latest) return null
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
