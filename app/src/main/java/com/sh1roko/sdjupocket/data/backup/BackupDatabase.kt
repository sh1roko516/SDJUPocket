package com.sh1roko.sdjupocket.data.backup

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.sh1roko.sdjupocket.automation.ReminderSettings
import com.sh1roko.sdjupocket.core.storage.writeTransaction
import com.sh1roko.sdjupocket.data.local.SchoolTimestamps
import com.sh1roko.sdjupocket.data.local.StudyCredentials
import com.sh1roko.sdjupocket.data.local.UserSettings
import com.sh1roko.sdjupocket.data.local.db.AcademicHeader
import com.sh1roko.sdjupocket.data.local.db.AcademicRow
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.local.db.SchoolAccountId
import com.sh1roko.sdjupocket.data.local.db.EXAM_TABLES_KEY
import com.sh1roko.sdjupocket.data.local.db.ExamTables
import com.sh1roko.sdjupocket.data.local.db.examTables
import com.sh1roko.sdjupocket.data.local.db.mergeExamTables
import com.sh1roko.sdjupocket.data.local.db.academicHeaders
import com.sh1roko.sdjupocket.data.local.db.academicRows
import com.sh1roko.sdjupocket.data.local.db.scheduleRules
import com.sh1roko.sdjupocket.data.local.db.values
import com.sh1roko.sdjupocket.data.mapping.AcademicSection
import com.sh1roko.sdjupocket.data.mapping.gradeKeys
import com.sh1roko.sdjupocket.data.mapping.validate
import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.CardTx
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.school.SchoolId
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
    skipFutureHistory: Boolean = false,
    checkActive: () -> Unit,
): AccountBackup {
    val readings: List<ElecReading>
    val transactions: List<CardTx>
    val balances: List<BalanceSnapshot>
    val courses: List<CourseBackup>
    val source: SchoolAccountId
    val academic: AcademicExport
    val tables: ExamTables
    val rules: List<ScheduleRule>
    synchronized(this) {
        val id = findAccount(owner)?.id ?: -1L
        source = SchoolAccountId(schedule.school, id)
        val original = schedule.school == SchoolId.Sdju
        var remaining = BackupCodec.MAX_ROWS
        fun <T> read(table: String, columns: String, row: Cursor.() -> T): List<T> {
            if (!original) return emptyList()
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
        val raw = courseRows(source, limit = allowed + 1)
        if (raw.size > allowed) throw BackupFailure("课表记录过多，已超出备份上限")
        courses = raw.map(schedule::readCourse)
        val headers = academicHeaders(source, BackupCodec.MAX_ROWS + 1)
        academic = academicForExport(headers, skipFutureHistory) { keys -> academicRows(source, keys) }
        rules = scheduleRules(source)
        tables = try {
            examTables(source)
        } catch (_: IllegalArgumentException) {
            throw BackupFailure("本地考试表格异常，请在「考试安排 → 来源」检查后重新导出")
        }
    }
    // The exported rows are frozen. Do not hold the database monitor while decoding old history,
    // checking the session or observing cancellation.
    checkActive()
    academic.verifyOmitted(checkActive) { keys -> academicRows(source, keys) }
    return AccountBackup(
        owner = owner,
        room = room.takeIf { it.matches(Regex("[0-9]{6}")) && readings.any { row -> row.roomId == room } }.orEmpty(),
        readings = readings,
        transactions = transactions,
        balances = balances,
        courses = courses.map(schedule::forExport),
        academic = academic.rows,
        examTables = tables,
        omittedGradeTerms = academic.omittedCount,
        omittedFutureTerms = academic.futureCount,
        rules = rules,
        appearance = appearance,
        workspace = workspace,
        reminders = reminders,
        study = study,
        school = schedule.school,
    ).also { it.checkScope() }
}

internal class AcademicExport(
    val rows: List<AcademicRow>,
    private val omitted: List<AcademicHeader> = emptyList(),
    val futureCount: Int = 0,
) {
    val omittedCount get() = omitted.size

    fun verifyOmitted(checkActive: () -> Unit, read: (List<String>) -> List<AcademicRow>) {
        // Limit each database visit to four payloads. The order of an IN query is unspecified.
        omitted.asSequence().chunked(4).forEach { batch ->
            checkActive()
            val saved = read(batch.map { it.key }).associateBy { it.key }
            for (header in batch) {
                val row = saved[header.key]
                if (row == null || row.fetchedAt != header.fetchedAt || row.payload.size != header.bytes) {
                    throw BackupFailure("教务记录已更新，请重新导出")
                }
                checkAcademicCache { row.validate() }
            }
        }
    }
}

private inline fun <T> checkAcademicCache(read: () -> T): T = try {
    read()
} catch (_: IOException) {
    throw BackupFailure("教务缓存不完整，请刷新后重新导出")
} catch (_: IllegalArgumentException) {
    throw BackupFailure("教务缓存异常，请刷新后重新导出")
}

/** Freeze the current index, referenced terms and newest history that fits in a single snapshot. */
internal fun academicForExport(
    headers: List<AcademicHeader>,
    skipFutureHistory: Boolean = false,
    read: (List<String>) -> List<AcademicRow>,
): AcademicExport {
    if (headers.isEmpty()) return AcademicExport(emptyList())
    if (headers.size > BackupCodec.MAX_ROWS) throw BackupFailure("教务记录过多，已超出备份上限")
    fun load(batch: List<AcademicHeader>): List<AcademicRow> {
        if (batch.sumOf { it.bytes.toLong() } > BackupCodec.MAX_BYTES) throw BackupFailure("教务记录超过 16 MB 限制")
        return read(batch.map { it.key }).also { require(it.size == batch.size) }
    }
    return checkAcademicCache {
        require(headers.all { it.bytes in 1..AcademicRow.MAX_BYTES })
        val latest = SchoolTimestamps.latest()
        val oversized = headers.size > AcademicRow.MAX_ROWS
        val futureTerm = headers.any { it.key.startsWith("grade:") && it.fetchedAt > latest }
        if (!oversized && !futureTerm) return@checkAcademicCache AcademicExport(load(headers))
        require(headers.mapTo(hashSetOf()) { it.key }.size == headers.size)
        val index = headers.singleOrNull { it.key == AcademicSection.Grades.key }
            ?: throw BackupFailure("无法确定当前成绩目录，请刷新成绩后重新导出")
        val referenced = load(listOf(index)).single().gradeKeys().toSet()
        val (history, required) = headers.partition { it.key.startsWith("grade:") && it.key !in referenced }
        val remaining = AcademicRow.MAX_ROWS - required.size
        if (remaining < 0) throw BackupFailure("当前教务记录过多，已超出备份上限")
        val (future, valid) = history.partition { it.fetchedAt > latest }
        // Only the current index can prove a term is historical. Never skip an active term,
        // the index itself, a plan or an exam, even if permission was given on a previous attempt.
        if (required.any { it.fetchedAt > latest }) throw BackupFailure.invalidAcademicTime()
        if (future.isNotEmpty() && !skipFutureHistory) {
            throw BackupFailure(
                "目录外有 ${future.size} 个学期的成绩采集时间异常。请先核对设备时间，或选择跳过这些历史成绩后重新导出。",
                maySkipFutureHistory = true,
            )
        }
        val ordered = valid.sortedWith(compareByDescending<AcademicHeader> { it.fetchedAt }.thenBy { it.key })
        AcademicExport(load(required + ordered.take(remaining)), future + ordered.drop(remaining), future.size)
    }
}

/** Parse and normalize outside the account, school and database locks. */
internal class BackupMerge(
    val owner: String,
    val data: AccountBackup,
    val schedule: ScheduleArchive,
) {
    val latest = SchoolTimestamps.latest()

    init {
        data.checkOwner(owner, schedule.school)
        data.checkContents()
        data.checkAcademicTimes(latest)
    }

    val courses = schedule.preflight(data.courses)
    val rules = schedule.preflightRules(data.rules)
}

/** Snapshot IDs never travel across devices. Bind all inserts to the local owner. */
internal fun AppDatabase.merge(
    plan: BackupMerge,
    name: String,
    invalidateSchedule: (Set<String>) -> Unit,
    checkActive: () -> Unit,
): MergeResult {
    val owner = plan.owner
    val data = plan.data
    val schedule = plan.schedule
    return synchronized(this) {
        checkActive()
        val changedTerms = mutableSetOf<String>()
        var rulesModified = false
        var cardModified = false
        var meterModified = false
        val academicModified = mutableSetOf<String>()
        writeTransaction { db ->
            val id = findAccount(owner)?.id ?: upsertAccount(owner, name)
            val source = SchoolAccountId(schedule.school, id)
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
            val cardInserts = inserted
            cardModified = cardInserts > 0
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
            meterModified = inserted > cardInserts || updated > 0
            fun mergeNewer(
                table: String, values: ContentValues, condition: String, args: Array<String>,
            ): Boolean {
                if (add(table, values)) return true
                val count = db.update(table, values, condition, args)
                updated += count
                return count > 0
            }
            plan.courses.forEach { course ->
                val changed = mergeNewer(
                    "course_cache", source.bind(schedule.courseValues(course)),
                    "${SchoolAccountId.WHERE} AND term = ? AND fetchedAt < ?",
                    source.args(course.term, course.fetchedAt.toString()),
                )
                if (changed) changedTerms.add(course.term)
            }
            plan.rules.forEach { rule ->
                val changed = mergeNewer(
                    "schedule_rule", source.bind(schedule.ruleValues(rule)),
                    "${SchoolAccountId.WHERE} AND ruleId = ? AND updatedAt < ?",
                    source.args(rule.id, rule.updatedAt.toString()),
                )
                if (changed) rulesModified = true
            }
            val newExams = try {
                db.mergeExamTables(source, data.examTables)
            } catch (_: IllegalArgumentException) {
                throw BackupFailure("考试表格无法合并，请检查本机数据或移除不需要的批次后重试")
            }
            if (newExams > 0) {
                inserted += newExams
                academicModified.add(EXAM_TABLES_KEY)
            }
            data.academic.forEach { row ->
                val changed = mergeNewer(
                    "academic_cache", row.values(source),
                    "${SchoolAccountId.WHERE} AND kind = ? AND (fetchedAt < ? OR fetchedAt > ?)",
                    source.args(row.key, row.fetchedAt.toString(), plan.latest.toString()),
                )
                if (changed) academicModified.add(row.key)
            }
            checkActive()
            MergeResult(
                inserted, updated, data.size - inserted - updated,
                unreadableTerms = data.courses.size - plan.courses.size,
                invalidRuleTimes = data.rules.size - plan.rules.size,
            )
        }.also {
            if (cardModified) cardChanged()
            if (meterModified) readingsChanged()
            if (academicModified.isNotEmpty()) academicRestores.record(schedule.school, owner, academicModified)
            if (changedTerms.isNotEmpty()) invalidateSchedule(changedTerms)
            if (rulesModified) rulesChanged(schedule.school)
        }
    }
}
