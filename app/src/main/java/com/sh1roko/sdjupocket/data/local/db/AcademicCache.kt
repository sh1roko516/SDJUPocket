package com.sh1roko.sdjupocket.data.local.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.sh1roko.sdjupocket.core.storage.writeTransaction
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** Readers check without taking a database lock. Record changes after commit under the DB monitor. */
internal class AcademicRestores {
    private val versions = ConcurrentHashMap<Pair<String, String>, MutableStateFlow<Long>>()

    private fun counter(owner: String, section: String) =
        versions.getOrPut(owner to section) { MutableStateFlow(0L) }

    fun observe(owner: String, section: String): StateFlow<Long> = counter(owner, section)
    fun version(owner: String, section: String) = versions[owner to section]?.value ?: 0L

    fun record(owner: String, keys: Set<String>) {
        keys.mapTo(mutableSetOf()) { if (it.startsWith("grade:")) "grades" else it }.forEach { section ->
            counter(owner, section).update { it + 1 }
        }
    }
}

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
    owner: String, name: String, rows: List<AcademicRow>, expectedRevision: Long, checkActive: () -> Unit,
) = synchronized(this) {
    checkActive()
    if (academicRestores.version(owner, rows.first().key) != expectedRevision) return@synchronized false
    writeTransaction { db ->
        val id = upsertAccount(owner, name)
        check(id >= 0)
        for (r in rows) {
            checkActive()
            check(db.insertWithOnConflict("academic_cache", null, r.values(id), SQLiteDatabase.CONFLICT_REPLACE) >= 0)
        }
        checkActive()
    }
    true
}
