package com.sh1roko.sdjupocket.data.local.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.sh1roko.sdjupocket.core.storage.writeTransaction

internal class AcademicRow(val key: String, val fetchedAt: Long, val payload: ByteArray) {
    companion object {
        const val MAX_BYTES = 1024 * 1024
        const val MAX_ROWS = 131 // exams + plan + ordered semester index + up to 128 terms
    }
}

internal fun AppDatabase.academicRows(id: Long, section: String? = null): List<AcademicRow> = synchronized(this) {
    val filter = when (section) {
        null -> ""
        "grades" -> " AND (kind = 'grades' OR kind GLOB 'grade:*')"
        "exams", "plan" -> " AND kind = '$section'"
        else -> error("Unknown academic section")
    }
    readableDatabase.rawQuery(
        "SELECT kind, fetchedAt, payload FROM academic_cache WHERE accountId = ?$filter", arrayOf(id.toString()),
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(AcademicRow(cursor.getString(0), cursor.getLong(1), cursor.getBlob(2)))
        }
    }
}

internal fun AcademicRow.values(id: Long) = ContentValues().apply {
    put("accountId", id)
    put("kind", key)
    put("fetchedAt", fetchedAt)
    put("payload", payload)
}

internal fun AppDatabase.saveAcademic(
    owner: String, name: String, rows: List<AcademicRow>, checkOwner: () -> Unit, expectedRevision: Long,
) = synchronized(this) {
    checkOwner()
    if (academicRestoreRevision != expectedRevision) return@synchronized
    writeTransaction { db ->
        val id = upsertAccount(owner, name)
        check(id >= 0)
        for (r in rows) {
            check(db.insertWithOnConflict("academic_cache", null, r.values(id), SQLiteDatabase.CONFLICT_REPLACE) >= 0)
        }
        checkOwner()
    }
}
