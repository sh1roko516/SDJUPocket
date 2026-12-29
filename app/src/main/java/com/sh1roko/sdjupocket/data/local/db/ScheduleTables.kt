package com.sh1roko.sdjupocket.data.local.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.sh1roko.sdjupocket.school.SchoolId

/** The account ID belongs to this database. It must never come from an archive. */
internal data class ScheduleOwner(val school: SchoolId, val accountId: Long) {
    fun args(vararg tail: String) = arrayOf(accountId.toString(), school.value, *tail)

    fun bind(values: ContentValues) = values.apply {
        require(accountId >= 0L)
        put("accountId", accountId)
        put("schoolId", school.value)
    }

    companion object {
        const val WHERE = "accountId = ? AND schoolId = ?"
    }
}

/**
 * SQLiteOpenHelper runs creation and upgrade in one transaction. Rebuild both unique keys,
 * copying old payloads entirely in SQLite, including rows too large for a CursorWindow.
 */
internal fun createScheduleTables(db: SQLiteDatabase, oldVersion: Int = 0) {
    val hasCourses = oldVersion >= 2
    val hasRules = oldVersion >= 6
    if (hasCourses) db.execSQL("ALTER TABLE course_cache RENAME TO old_course_cache")
    if (hasRules) db.execSQL("ALTER TABLE schedule_rule RENAME TO old_schedule_rule")

    db.execSQL(
        """CREATE TABLE course_cache (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            accountId INTEGER NOT NULL,
            schoolId TEXT NOT NULL,
            term TEXT NOT NULL DEFAULT '',
            fetchedAt INTEGER NOT NULL DEFAULT 0,
            payloadJson TEXT NOT NULL,
            UNIQUE(accountId, schoolId, term)
        )""",
    )
    db.execSQL(
        """CREATE TABLE schedule_rule (
            accountId INTEGER NOT NULL,
            schoolId TEXT NOT NULL,
            ruleId TEXT NOT NULL,
            updatedAt INTEGER NOT NULL,
            payload BLOB NOT NULL,
            PRIMARY KEY(accountId, schoolId, ruleId)
        )""",
    )
    if (hasCourses) {
        db.execSQL(
            """INSERT INTO course_cache(id, accountId, schoolId, term, fetchedAt, payloadJson)
               SELECT id, accountId, ?, term, fetchedAt, payloadJson FROM old_course_cache""",
            arrayOf(SchoolId.Sdju.value),
        )
        db.execSQL("DROP TABLE old_course_cache")
    }
    if (hasRules) {
        db.execSQL(
            """INSERT INTO schedule_rule(accountId, schoolId, ruleId, updatedAt, payload)
               SELECT accountId, ?, ruleId, updatedAt, payload FROM old_schedule_rule""",
            arrayOf(SchoolId.Sdju.value),
        )
        db.execSQL("DROP TABLE old_schedule_rule")
    }
    // Rows sharing this prefix are already in rowid order for the bounded backup scan.
    db.execSQL("CREATE INDEX idx_course_owner ON course_cache(accountId, schoolId)")
}
