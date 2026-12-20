package com.sh1roko.sdjupocket.data.local.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleRuleCodec

internal fun createScheduleRules(db: SQLiteDatabase) {
    db.execSQL(
        """CREATE TABLE IF NOT EXISTS schedule_rule (
            accountId INTEGER NOT NULL,
            ruleId TEXT NOT NULL,
            updatedAt INTEGER NOT NULL,
            payload BLOB NOT NULL,
            PRIMARY KEY(accountId, ruleId)
        )""",
    )
}

internal fun AppDatabase.scheduleRules(id: Long): List<ScheduleRule> = synchronized(this) {
    readableDatabase.rawQuery(
        "SELECT payload FROM schedule_rule WHERE accountId = ? ORDER BY updatedAt DESC, ruleId",
        arrayOf(id.toString()),
    ).use { cursor ->
        buildList { while (cursor.moveToNext()) add(ScheduleRuleCodec.decode(cursor.getBlob(0))) }
    }
}

internal fun ScheduleRule.values() = ContentValues().apply {
    put("ruleId", id)
    put("updatedAt", updatedAt)
    put("payload", ScheduleRuleCodec.encode(this@values))
}

internal fun AppDatabase.saveRule(account: Long, rule: ScheduleRule, remove: Boolean) = synchronized(this) {
    require(account >= 0)
    if (remove) {
        writableDatabase.delete("schedule_rule", "accountId = ? AND ruleId = ?", arrayOf(account.toString(), rule.id))
    } else {
        val fields = rule.values().apply { put("accountId", account) }
        check(writableDatabase.replaceOrThrow("schedule_rule", null, fields) >= 0)
    }
    rulesChanged()
}
