package com.sh1roko.sdjupocket.data.backup

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.sh1roko.sdjupocket.data.local.StudyCredentials
import com.sh1roko.sdjupocket.data.local.UserSettings
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.local.db.academicRows
import com.sh1roko.sdjupocket.data.local.db.values
import com.sh1roko.sdjupocket.data.local.db.scheduleRules
import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.CardTx
import com.sh1roko.sdjupocket.data.model.ElecReading
import org.json.JSONObject

internal data class MergeResult(val inserted: Int, val updated: Int, val skipped: Int)

internal fun AppDatabase.snapshot(owner: String, room: String, study: StudyCredentials?, appearance: UserSettings? = null): AccountBackup = synchronized(this) {
    val id = findAccount(owner)?.id ?: -1L
    var remaining = BackupCodec.MAX_ROWS
    fun <T> read(table: String, columns: String, row: Cursor.() -> T): List<T> {
        val sql = "SELECT $columns FROM $table WHERE accountId = ? ORDER BY id LIMIT " + (remaining + 1)
        return readableDatabase.rawQuery(sql, arrayOf(id.toString())).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    if (--remaining < 0) throw BackupFailure("单次备份最多支持 10 万条记录")
                    add(cursor.row())
                }
            }
        }
    }
    val readings = read("elec_reading", "roomId,date,usage,balance") {
        ElecReading(getString(0), getString(1), getDouble(2), if (isNull(3)) null else getDouble(3))
    }
    AccountBackup(
        owner = owner,
        room = room.takeIf { it.matches(Regex("[0-9]{6}")) && readings.any { row -> row.roomId == room } }.orEmpty(),
        readings = readings,
        transactions = read("card_tx", "txId,time,merchant,amount,type") {
            CardTx(getString(0), getString(1), getString(2), getDouble(3), getString(4))
        },
        balances = read("balance_snapshot", "date,balance") { BalanceSnapshot(getString(0), getDouble(1)) },
        courses = read("course_cache", "term,fetchedAt,payloadJson") { CourseBackup(getString(0), getLong(1), getString(2)) },
        academic = academicRows(id),
        rules = scheduleRules(id),
        appearance = appearance,
        study = study,
    )
}

/** Snapshot ids never travel across devices. Bind all inserts to the local account and its unique keys. */
internal fun AppDatabase.merge(
    owner: String,
    name: String,
    data: AccountBackup,
    checkActive: () -> Unit,
): MergeResult {
    data.checkOwner(owner)
    data.courses.forEach { course ->
        val json = JSONObject(course.payload)
        for (key in json.keys()) {
            val items = json.optJSONArray(key) ?: continue
            for (i in 0 until items.length()) {
                val week = items.optJSONObject(i)?.optInt("weekIndex", 0) ?: continue
                require(week in 0..60)
            }
        }
    }
    return synchronized(this) {
        checkActive()
        val db = writableDatabase
        db.beginTransaction()
        try {
            val id = upsertAccount(owner, name)
            check(id >= 0)
            var inserted = insertCardTx(id, data.transactions)
            var updated = 0
            fun add(table: String, values: ContentValues): Boolean {
                values.put("accountId", id)
                if (db.insertWithOnConflict(table, null, values, SQLiteDatabase.CONFLICT_IGNORE) < 0) return false
                inserted++
                return true
            }
            data.balances.forEach { row ->
                add("balance_snapshot", ContentValues().apply {
                    put("date", row.date)
                    put("balance", row.balance)
                })
            }
            data.readings.forEach { row ->
                val values = ContentValues().apply {
                    put("roomId", row.roomId)
                    put("date", row.date)
                    put("usage", row.yesterdayUsage)
                    put("balance", row.balance)
                }
                if (!add("elec_reading", values)) {
                    val args = arrayOf(id.toString(), row.roomId, row.date)
                    val key = "accountId = ? AND roomId = ? AND date = ?"
                    val missing = db.rawQuery("SELECT usage,balance FROM elec_reading WHERE $key", args).use {
                        check(it.moveToFirst())
                        ContentValues().apply {
                            if (it.getDouble(0) < 0 && row.yesterdayUsage >= 0) put("usage", row.yesterdayUsage)
                            if (it.isNull(1) && row.balance != null) put("balance", row.balance)
                        }
                    }
                    if (missing.size() > 0) updated += db.update("elec_reading", missing, key, args)
                }
            }
            data.courses.forEach { course ->
                val values = ContentValues().apply {
                    put("term", course.term)
                    put("fetchedAt", course.fetchedAt)
                    put("payloadJson", course.payload)
                }
                if (!add("course_cache", values)) {
                    updated += db.update(
                        "course_cache", values, "accountId = ? AND term = ? AND fetchedAt < ?",
                        arrayOf(id.toString(), course.term, course.fetchedAt.toString()),
                    )
                }
            }
            data.rules.forEach { rule ->
                val values = rule.values()
                if (!add("schedule_rule", values)) {
                    updated += db.update(
                        "schedule_rule", values, "accountId = ? AND ruleId = ? AND updatedAt < ?",
                        arrayOf(id.toString(), rule.id, rule.updatedAt.toString()),
                    )
                }
            }
            data.academic.forEach { row ->
                val values = row.values(id)
                if (!add("academic_cache", values)) {
                    updated += db.update(
                        "academic_cache", values, "accountId = ? AND kind = ? AND fetchedAt < ?",
                        arrayOf(id.toString(), row.key, row.fetchedAt.toString()),
                    )
                }
            }
            checkActive()
            db.setTransactionSuccessful()
            MergeResult(inserted, updated, data.size - inserted - updated)
        } finally {
            db.endTransaction()
            if (data.rules.isNotEmpty()) rulesChanged()
        }
    }
}
