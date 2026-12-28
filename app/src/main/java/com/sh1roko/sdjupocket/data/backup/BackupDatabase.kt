package com.sh1roko.sdjupocket.data.backup

import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.local.db.AcademicRow
import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.sh1roko.sdjupocket.automation.ReminderSettings
import com.sh1roko.sdjupocket.core.storage.writeTransaction
import com.sh1roko.sdjupocket.data.local.StudyCredentials
import com.sh1roko.sdjupocket.data.local.UserSettings
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.local.db.academicRows
import com.sh1roko.sdjupocket.data.local.db.values
import com.sh1roko.sdjupocket.data.local.db.scheduleRules
import com.sh1roko.sdjupocket.data.mapping.AcademicSection
import com.sh1roko.sdjupocket.data.mapping.validate
import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.CardTx
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.workspace.WorkspaceState
import java.io.IOException

internal data class MergeResult(
    val inserted: Int,
    val updated: Int,
    val skipped: Int,
    val unreadableTerms: Int = 0,
    val invalidRuleTimes: Int = 0,
)

internal fun AppDatabase.snapshot(
    owner: String,
    room: String,
    study: StudyCredentials?,
    appearance: UserSettings? = null,
    schedule: ScheduleArchive,
    workspace: WorkspaceState? = null,
    reminders: ReminderSettings? = null,
): AccountBackup {
    val readings: List<ElecReading>
    val transactions: List<CardTx>
    val balances: List<BalanceSnapshot>
    val courses: List<CourseBackup>
    val academic: List<AcademicRow>
    val rules: List<ScheduleRule>
    synchronized(this) {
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
        readings = read("elec_reading", "roomId,date,usage,balance") {
            ElecReading(getString(0), getString(1), getDouble(2), if (isNull(3)) null else getDouble(3))
        }
        transactions = read("card_tx", "txId,time,merchant,amount,type") {
            CardTx(getString(0), getString(1), getString(2), getDouble(3), getString(4))
        }
        balances = read("balance_snapshot", "date,balance") { BalanceSnapshot(getString(0), getDouble(1)) }
        val allowed = minOf(remaining, BackupCodec.MAX_COURSES)
        val raw = courseRows(id, limit = allowed + 1)
        if (raw.size > allowed) throw BackupFailure("课表记录过多，已超出备份上限")
        courses = raw.map(schedule::readCourse)
        academic = academicRows(id)
        rules = scheduleRules(id)
    }
    // Prepare oversized snapshots only after releasing the database lock.
    val exported = academicForExport(academic)
    return AccountBackup(
        owner = owner,
        room = room.takeIf { it.matches(Regex("[0-9]{6}")) && readings.any { row -> row.roomId == room } }.orEmpty(),
        readings = readings,
        transactions = transactions,
        balances = balances,
        courses = courses.map(schedule::forExport),
        academic = exported,
        omittedGradeTerms = academic.size - exported.size,
        rules = rules,
        appearance = appearance,
        workspace = workspace,
        reminders = reminders,
        study = study,
    )
}

/** Merges retain older semesters that may fill gaps in another device's newer index. */
internal fun academicForExport(rows: List<AcademicRow>): List<AcademicRow> {
    if (rows.size <= AcademicRow.MAX_ROWS) return rows
    val grades = AcademicSection.Grades
    val index = rows.singleOrNull { it.key == grades.key }
        ?: throw BackupFailure("无法确定当前成绩目录，请刷新成绩后重新导出")
    val referenced = try {
        // Validate even rows that may be omitted. Never hide a damaged record by trimming it.
        require(rows.mapTo(hashSetOf()) { it.key }.size == rows.size)
        rows.forEach { it.validate() }
        // Decode the directory alone. A failed refresh can leave a referenced row much older than the index.
        grades.decode(index, emptyMap()).mapTo(hashSetOf()) { "grade:${it.semester}" }
    } catch (_: IOException) {
        throw BackupFailure("教务缓存不完整，请刷新后重新导出")
    } catch (_: IllegalArgumentException) {
        throw BackupFailure("教务缓存异常，请刷新后重新导出")
    }
    val (history, required) = rows.partition { it.key.startsWith("grade:") && it.key !in referenced }
    val remaining = AcademicRow.MAX_ROWS - required.size
    if (remaining < 0) throw BackupFailure("当前教务记录过多，已超出备份上限")
    return required + history.sortedWith(compareByDescending<AcademicRow> { it.fetchedAt }.thenBy { it.key })
        .take(remaining)
}

/** Snapshot ids never travel across devices. Bind all inserts to the local account and its unique keys. */
internal fun AppDatabase.merge(
    owner: String,
    name: String,
    data: AccountBackup,
    schedule: ScheduleArchive,
    invalidateSchedule: (String, Set<String>) -> Unit = { _, _ -> },
    checkActive: () -> Unit,
): MergeResult {
    data.checkOwner(owner)
    val courses = schedule.preflight(data.courses)
    val rules = schedule.preflightRules(data.rules)
    return synchronized(this) {
        checkActive()
        val changedTerms = mutableSetOf<String>()
        var rulesModified = false
        val academicModified = mutableSetOf<String>()
        writeTransaction { db ->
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
            fun mergeNewer(
                table: String, values: ContentValues, condition: String, key: String, timestamp: Long,
            ): Boolean {
                if (add(table, values)) return true
                val count = db.update(table, values, condition, arrayOf(id.toString(), key, timestamp.toString()))
                updated += count
                return count > 0
            }
            courses.forEach { course ->
                val changed = mergeNewer(
                    "course_cache", schedule.courseValues(course), "accountId = ? AND term = ? AND fetchedAt < ?",
                    course.term, course.fetchedAt,
                )
                if (changed) changedTerms.add(course.term)
            }
            rules.forEach { rule ->
                val changed = mergeNewer(
                    "schedule_rule", schedule.ruleValues(rule), "accountId = ? AND ruleId = ? AND updatedAt < ?",
                    rule.id, rule.updatedAt,
                )
                if (changed) rulesModified = true
            }
            data.academic.forEach { row ->
                val changed = mergeNewer(
                    "academic_cache", row.values(id), "accountId = ? AND kind = ? AND fetchedAt < ?",
                    row.key, row.fetchedAt,
                )
                if (changed) academicModified.add(row.key)
            }
            checkActive()
            MergeResult(
                inserted, updated, data.size - inserted - updated,
                unreadableTerms = data.courses.size - courses.size,
                invalidRuleTimes = data.rules.size - rules.size,
            )
        }.also {
            if (academicModified.isNotEmpty()) academicRestores.record(owner, academicModified)
            if (changedTerms.isNotEmpty()) invalidateSchedule(owner, changedTerms)
            if (rulesModified) rulesChanged()
        }
    }
}
