package com.sh1roko.sdjupocket.data.local.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.sh1roko.sdjupocket.core.storage.writeTransaction
import com.sh1roko.sdjupocket.school.SchoolId
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** Readers check without taking a database lock. Record changes after commit under the DB monitor. */
internal class AcademicRestores {
    private data class Key(val school: SchoolId, val owner: String, val section: String)
    private val versions = ConcurrentHashMap<Key, MutableStateFlow<Long>>()

    private fun counter(school: SchoolId, owner: String, section: String) =
        versions.getOrPut(Key(school, owner, section)) { MutableStateFlow(0L) }

    fun observe(school: SchoolId, owner: String, section: String): StateFlow<Long> = counter(school, owner, section)
    fun version(school: SchoolId, owner: String, section: String) = versions[Key(school, owner, section)]?.value ?: 0L

    fun record(school: SchoolId, owner: String, keys: Set<String>) {
        keys.mapTo(mutableSetOf()) { if (it.startsWith("grade:")) "grades" else it }.forEach { section ->
            counter(school, owner, section).update { it + 1 }
        }
    }
}

internal class AcademicRow(val key: String, val fetchedAt: Long, val payload: ByteArray) {
    companion object {
        const val MAX_BYTES = 1024 * 1024
        const val MAX_ROWS = 131 // exams + plan + ordered semester index + up to 128 terms
    }
}

/** Keep archive selection independent of the number of historical grade payloads in this database. */
internal class AcademicHeader(val key: String, val fetchedAt: Long, val bytes: Int)

internal fun AppDatabase.academicHeaders(source: SchoolAccountId, limit: Int) = synchronized(this) {
    require(limit > 0)
    readableDatabase.rawQuery(
        "SELECT kind, fetchedAt, length(payload) FROM academic_cache WHERE ${SchoolAccountId.WHERE} LIMIT ?",
        source.args(limit.toString()),
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(AcademicHeader(cursor.getString(0), cursor.getLong(1), cursor.getInt(2)))
        }
    }
}

/** One indexed query per batch, including the school and login even for known semester keys. */
internal fun AppDatabase.academicRows(source: SchoolAccountId, keys: List<String>): List<AcademicRow> = synchronized(this) {
    if (keys.isEmpty()) return@synchronized emptyList()
    require(keys.size <= AcademicRow.MAX_ROWS)
    val placeholders = keys.joinToString(",") { "?" }
    readableDatabase.rawQuery(
        "SELECT kind, fetchedAt, payload FROM academic_cache WHERE ${SchoolAccountId.WHERE} AND kind IN ($placeholders)",
        source.args(*keys.toTypedArray()),
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(AcademicRow(cursor.getString(0), cursor.getLong(1), cursor.getBlob(2)))
        }
    }
}

internal fun AcademicRow.values(source: SchoolAccountId) = source.bind(ContentValues()).apply {
    put("kind", key)
    put("fetchedAt", fetchedAt)
    put("payload", payload)
}

internal fun AppDatabase.saveAcademic(
    school: SchoolId, owner: String, name: String, rows: List<AcademicRow>,
    expectedRevision: Long, checkActive: () -> Unit,
) = synchronized(this) {
    checkActive()
    if (academicRestores.version(school, owner, rows.first().key) != expectedRevision) return@synchronized false
    writeTransaction { db ->
        val id = findAccount(owner)?.id ?: upsertAccount(owner, name)
        val source = SchoolAccountId(school, id)
        for (r in rows) {
            checkActive()
            check(db.insertWithOnConflict("academic_cache", null, r.values(source), SQLiteDatabase.CONFLICT_REPLACE) >= 0)
        }
        checkActive()
    }
    true
}
