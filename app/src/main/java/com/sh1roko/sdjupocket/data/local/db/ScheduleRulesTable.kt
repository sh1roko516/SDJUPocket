package com.sh1roko.sdjupocket.data.local.db

import android.content.ContentValues
import com.sh1roko.sdjupocket.data.local.ScheduleRuleEdit
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleRuleCodec

internal fun AppDatabase.scheduleRules(owner: SchoolAccountId): List<ScheduleRule> = synchronized(this) {
    if (owner.accountId < 0L) return@synchronized emptyList()
    val slots = ScheduleRuleCodec.storageSlots(owner.school)
    readableDatabase.rawQuery(
        "SELECT payload FROM schedule_rule WHERE ${SchoolAccountId.WHERE} ORDER BY updatedAt DESC, ruleId",
        owner.args(),
    ).use { cursor ->
        buildList { while (cursor.moveToNext()) add(ScheduleRuleCodec.decode(cursor.getBlob(0), slots)) }
    }
}

internal fun ScheduleRule.values(slotCount: Int) = ContentValues().apply {
    put("ruleId", id)
    put("updatedAt", updatedAt)
    put("payload", ScheduleRuleCodec.encode(this@values, slotCount))
}

internal fun AppDatabase.saveRule(owner: SchoolAccountId, edit: ScheduleRuleEdit) = synchronized(this) {
    require(owner.accountId >= 0L)
    val where = "${SchoolAccountId.WHERE} AND ruleId = ?"
    val args = owner.args(edit.id)
    val slots = ScheduleRuleCodec.storageSlots(owner.school)
    val current = readableDatabase.query("schedule_rule", arrayOf("payload"), where, args, null, null, null).use {
        if (it.moveToFirst()) ScheduleRuleCodec.decode(it.getBlob(0), slots) else null
    }
    val rule = edit.resolve(current)
    if (rule == null) {
        check(writableDatabase.delete("schedule_rule", where, args) == 1)
    } else {
        val fields = owner.bind(rule.values(slots))
        check(writableDatabase.replaceOrThrow("schedule_rule", null, fields) >= 0)
    }
    rulesChanged(owner.school)
}
