package com.sh1roko.sdjupocket.data.backup

import android.content.ContentValues
import android.database.Cursor
import com.sh1roko.sdjupocket.data.local.db.values
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.JwglException
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.remote.jwgl.ScheduleParser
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

    override fun preflight(courses: List<CourseBackup>): List<CourseBackup> =
        courses.filter { course ->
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
            val term = AcademicTerm.parseKey(course.term) ?: return@filter true
            try {
                ScheduleParser.parse(json, term)
                true
            } catch (_: JwglException) {
                false
            }
        }

    override fun courseValues(course: CourseBackup) = ContentValues().apply {
        put("term", course.term)
        put("fetchedAt", course.fetchedAt)
        put("payloadJson", course.payload)
    }

    override fun ruleValues(rule: ScheduleRule) = rule.values()
}
