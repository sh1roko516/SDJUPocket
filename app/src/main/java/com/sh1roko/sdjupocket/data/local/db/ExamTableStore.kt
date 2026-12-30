package com.sh1roko.sdjupocket.data.local.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.sh1roko.sdjupocket.core.storage.writeTransaction
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.session.AcademicAccount
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.school.SchoolSources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext

/** Distinct from "exams": local edits must never cancel a portal refresh or change its cache revision. */
internal const val EXAM_TABLES_KEY = "exam_tables"
private const val CHUNK = 256 * 1024

/** The caller owns the database monitor. Do not ask a small Android CursorWindow for a whole MiB. */
private fun SQLiteDatabase.tables(source: SchoolAccountId): ExamTables {
    val query = "SELECT length(payload), substr(payload, ?, $CHUNK) FROM exam_tables WHERE ${SchoolAccountId.WHERE}"
    fun part(offset: Int) = rawQuery(query, arrayOf((offset + 1).toString(), *source.args()))
    val bytes = part(0).use { cursor ->
        if (!cursor.moveToFirst()) return ExamTables.EMPTY
        val size = cursor.getInt(0)
        require(size in 2..ExamTables.MAX_BYTES)
        val head = cursor.getBlob(1)
        if (head.size == size) return ExamTables.decode(head)
        head.copyOf(size)
    }
    for (offset in CHUNK until bytes.size step CHUNK) {
        part(offset).use {
            require(it.moveToFirst() && it.getInt(0) == bytes.size)
            it.getBlob(1).copyInto(bytes, offset)
        }
    }
    return ExamTables.decode(bytes)
}

internal fun AppDatabase.examTables(source: SchoolAccountId) = synchronized(this) {
    readableDatabase.tables(source)
}

private fun SQLiteDatabase.replaceTables(source: SchoolAccountId, bytes: ByteArray?) {
    if (bytes == null) {
        delete("exam_tables", SchoolAccountId.WHERE, source.args())
    } else {
        val values = source.bind(ContentValues()).apply { put("payload", bytes) }
        check(insertWithOnConflict("exam_tables", null, values, SQLiteDatabase.CONFLICT_REPLACE) >= 0)
    }
}

/** Backup merges inside the caller's transaction. Publish EXAM_TABLES_KEY only after commit. */
internal fun SQLiteDatabase.mergeExamTables(source: SchoolAccountId, incoming: ExamTables): Int {
    if (incoming.count == 0) return 0
    val current = tables(source)
    val merged = current.merge(incoming)
    if (merged !== current) replaceTables(source, merged.encode())
    return merged.count - current.count
}

private fun AppDatabase.saveExamTables(account: AcademicAccount, revision: Long, bytes: ByteArray?) = synchronized(this) {
    val school = account.school
    val owner = account.owner
    require(academicRestores.version(school, owner, EXAM_TABLES_KEY) == revision) {
        "考试表格已在其他窗口更新，请重新核对"
    }
    writeTransaction { db ->
        val id = findAccount(owner)?.id ?: upsertAccount(owner, account.name)
        db.replaceTables(SchoolAccountId(school, id), bytes)
    }
    academicRestores.record(school, owner, setOf(EXAM_TABLES_KEY))
}

internal class ExamTableStore(
    private val visit: SchoolSources.Visit<*>,
    private val session: SessionStore,
    private val modules: ModuleStore,
    database: () -> AppDatabase,
    val current: () -> Boolean,
) {
    private val db by lazy(database)
    private val owner = session.loginName
    private val school = visit.source.id
    val revisions get() = db.academicRestores.observe(school, owner, EXAM_TABLES_KEY)

    fun read(): ExamTables {
        if (!current()) throw CancellationException()
        val id = db.findAccount(owner)?.id ?: return ExamTables.EMPTY
        return db.examTables(SchoolAccountId(school, id))
    }

    suspend fun save(revision: Long, next: ExamTables) {
        if (!current()) throw CancellationException()
        val account = AcademicAccount(session.accounts, modules, visit, { session.loginName }, { session.userName })
        val bytes = if (next.count == 0) null else next.encode()
        account.commit(currentCoroutineContext()) {
            if (!current() || account.owner != owner) throw CancellationException()
            db.saveExamTables(account, revision, bytes)
        }
    }
}
