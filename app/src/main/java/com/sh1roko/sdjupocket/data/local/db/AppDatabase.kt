package com.sh1roko.sdjupocket.data.local.db

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.sh1roko.sdjupocket.core.storage.writeTransaction
import com.sh1roko.sdjupocket.data.local.CampusDataChanges
import com.sh1roko.sdjupocket.data.local.SchoolTimestamps
import com.sh1roko.sdjupocket.data.model.Account
import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.CardTx
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.ElectricityHistory
import com.sh1roko.sdjupocket.data.model.SchedulePayload
import com.sh1roko.sdjupocket.school.SchoolId
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * 本地库（手写 SQLite）。
 *
 * 选型说明：本轮没有用 Room+KSP —— AGP 9 + Kotlin 2.4 + `android.newDsl=false` 下 KSP 版本匹配风险较大，
 * 手写 SQLiteOpenHelper 零新依赖、可离线验证；表结构与唯一键按需求实现，后续换 Room 只需替换这一层。
 *
 * 表：
 * - account(id, studentNo UNIQUE, name)
 * - elec_reading(accountId, roomId, date, usage, balance) UNIQUE(accountId, roomId, date)，usage 为抄表日前一天用量
 * - card_tx(accountId, txId, time, merchant, amount, type) UNIQUE(accountId, txId)
 * - balance_snapshot(accountId, date, balance) UNIQUE(accountId, date)
 * - course_cache、schedule_rule 的建表与历史迁移见 [createScheduleTables]。
 * - academic_cache 按学校、账号和栏目隔离，分学期成绩保留独立采集时间。
 * - exam_tables 只保存用户确认导入的考试表格，与教务缓存分开维护。
 */
class AppDatabase(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION,
) {

    internal val academicRestores = AcademicRestores()

    // These reads also change when another window imports a backup, outside the live repositories.
    private val meterRevision = MutableStateFlow(0L)
    private val cardRevision = MutableStateFlow(0L)
    internal val meterChanges: StateFlow<Long> get() = meterRevision
    internal val cardChanges: StateFlow<Long> get() = cardRevision
    internal fun readingsChanged() = meterRevision.update { it + 1 }
    internal fun cardChanged() = cardRevision.update { it + 1 }

    // The active account is managed by ScheduleHost. Subscribing never opens the database.
    private val ruleRevisions = ConcurrentHashMap<SchoolId, MutableStateFlow<Long>>()
    private fun ruleRevision(school: SchoolId) = ruleRevisions.getOrPut(school) { MutableStateFlow(0L) }
    internal fun ruleChanges(school: SchoolId): StateFlow<Long> = ruleRevision(school)
    internal fun rulesChanged(school: SchoolId) {
        ruleRevision(school).update { it + 1 }
        CampusDataChanges.notifyChanged()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE account (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                studentNo TEXT NOT NULL UNIQUE,
                name TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE elec_reading (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                accountId INTEGER NOT NULL,
                roomId TEXT NOT NULL DEFAULT '',
                date TEXT NOT NULL,
                usage REAL NOT NULL DEFAULT 0,
                balance REAL,
                UNIQUE(accountId, roomId, date)
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE card_tx (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                accountId INTEGER NOT NULL,
                txId TEXT NOT NULL,
                time TEXT NOT NULL,
                merchant TEXT NOT NULL DEFAULT '',
                amount REAL NOT NULL DEFAULT 0,
                type TEXT NOT NULL DEFAULT '',
                UNIQUE(accountId, txId)
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE balance_snapshot (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                accountId INTEGER NOT NULL,
                date TEXT NOT NULL,
                balance REAL NOT NULL DEFAULT 0,
                UNIQUE(accountId, date)
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_elec_account_date ON elec_reading(accountId, date)")
        db.execSQL("CREATE INDEX idx_card_account_time ON card_tx(accountId, time)")
        db.execSQL("CREATE INDEX idx_balance_account_date ON balance_snapshot(accountId, date)")
        createScheduleTables(db)
        createAcademicCache(db)
        createExamTables(db)
    }

    /**
     * v2：新增 course_cache（课表离线缓存，按 accountId+term 唯一，不设 TTL）。
     * v3：用电记录按房间区分。
     * v4：沿用 v3 表结构。历史查询起点由读写条件控制，升级时保留更早的本地记录。
     * v5：新增教务缓存。v6：新增账号隔离的课表规则，保留原始教务课表。
     * v7：按学校与账号隔离课表、来源和课程规则。旧数据归上海电机学院。
     * v8：考试、成绩目录、每学期成绩和培养方案采用同一归属规则。
     * v9：独立的本地考试表格。升级后保持为空，教务缓存原样保留。
     */
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 7) createScheduleTables(db, oldVersion)
        if (oldVersion < 8) createAcademicCache(db, oldVersion)
        if (oldVersion < 9) createExamTables(db)
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE elec_reading RENAME TO elec_reading_old")
            db.execSQL("""
                CREATE TABLE elec_reading (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    accountId INTEGER NOT NULL,
                    roomId TEXT NOT NULL DEFAULT '',
                    date TEXT NOT NULL,
                    usage REAL NOT NULL DEFAULT 0,
                    balance REAL,
                    UNIQUE(accountId, roomId, date)
                )
            """.trimIndent())
            db.execSQL("INSERT INTO elec_reading SELECT * FROM elec_reading_old")
            db.execSQL("DROP TABLE elec_reading_old")
            db.execSQL("CREATE INDEX idx_elec_account_date ON elec_reading(accountId, date)")
        }
    }

    private fun createExamTables(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE exam_tables (
                accountId INTEGER NOT NULL,
                schoolId TEXT NOT NULL,
                payload BLOB NOT NULL,
                PRIMARY KEY(accountId, schoolId)
            )""",
        )
    }

    private fun createAcademicCache(db: SQLiteDatabase, oldVersion: Int = 0) {
        // SQLiteOpenHelper owns the transaction. Copy opaque rows without decoding them or
        // depending on the active school, a valid login, or Android's CursorWindow size.
        val migrate = oldVersion >= 5
        if (migrate) db.execSQL("ALTER TABLE academic_cache RENAME TO old_academic_cache")
        db.execSQL(
            """CREATE TABLE academic_cache (
                accountId INTEGER NOT NULL,
                schoolId TEXT NOT NULL,
                kind TEXT NOT NULL,
                fetchedAt INTEGER NOT NULL,
                payload BLOB NOT NULL,
                PRIMARY KEY(accountId, schoolId, kind)
            )""",
        )
        if (migrate) {
            db.execSQL(
                """INSERT INTO academic_cache(accountId, schoolId, kind, fetchedAt, payload)
                   SELECT accountId, ?, kind, fetchedAt, payload FROM old_academic_cache""",
                arrayOf(SchoolId.Sdju.value),
            )
            db.execSQL("DROP TABLE old_academic_cache")
        }
    }

    // ---------------- course_cache（课表离线缓存） ----------------

    internal data class CourseCacheRow(
        val owner: SchoolAccountId,
        val term: String,
        val fetchedAt: Long,
        val payloadJson: String,
    )

    /** 按账号、学校和学期覆盖写入。迁移旧缓存时保留已有数据。 */
    @Synchronized
    internal fun saveCourseCache(
        owner: SchoolAccountId, term: String, payloadJson: String, legacyTimestamp: Long? = null,
    ): Boolean {
        if (owner.accountId < 0L || payloadJson.isBlank()) return false
        val values = owner.bind(ContentValues()).apply {
            put("term", term)
            put("fetchedAt", legacyTimestamp ?: System.currentTimeMillis())
            put("payloadJson", payloadJson)
        }
        val saved = writableDatabase.insertWithOnConflict(
            "course_cache", null, values,
            if (legacyTimestamp == null) SQLiteDatabase.CONFLICT_REPLACE else SQLiteDatabase.CONFLICT_IGNORE,
        ) >= 0L
        if (saved) CampusDataChanges.notifyChanged()
        return saved
    }

    /** Compare the revision without copying the full calendar while holding the account commit lock. */
    @Synchronized
    internal fun checkCalendarRevision(owner: SchoolAccountId, key: String, expected: Long) {
        require(owner.accountId >= 0L)
        val revision = readableDatabase.query(
            "course_cache", arrayOf("fetchedAt"), "${SchoolAccountId.WHERE} AND term = ?",
            owner.args(key), null, null, null,
        ).use { if (it.moveToFirst()) it.getLong(0) else 0L }
        require(revision == expected) { "课表来源已变更，请重新读取后再操作" }
    }

    @Synchronized
    internal fun replaceCalendar(owner: SchoolAccountId, key: String, expected: Long, payload: String) {
        checkCalendarRevision(owner, key, expected)
        writableDatabase.replaceOrThrow("course_cache", null, owner.bind(ContentValues()).apply {
            put("term", key)
            put("fetchedAt", SchoolTimestamps.next(expected))
            put("payloadJson", payload)
        })
    }

    /** The semester picker needs only the indexed keys, not the schedule payloads. */
    @Synchronized
    internal fun courseCacheTerms(owner: SchoolAccountId): List<String> {
        if (owner.accountId < 0L) return emptyList()
        return readableDatabase.query(
            "course_cache", arrayOf("term"), SchoolAccountId.WHERE, owner.args(), null, null, null,
        ).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }
    }

    /** Only the requested semester may be used as an offline fallback. */
    internal fun loadCourseCache(owner: SchoolAccountId, term: String): CourseCacheRow? =
        courseRows(owner, term, limit = 1).singleOrNull()

    /**
     * Older builds stored the full, unbounded reply. Keep normal rows in the same query,
     * but never ask a CursorWindow to hold a multi-megabyte legacy TEXT value. A scalar
     * statement avoids that window and is bound to the account, school and row ID.
     */
    @Synchronized
    internal fun courseRows(owner: SchoolAccountId, term: String? = null, limit: Int): List<CourseCacheRow> {
        if (owner.accountId < 0L) return emptyList()
        require(limit > 0)
        val db = readableDatabase
        val clause = if (term == null) "" else " AND term = ?"
        val args = if (term == null) owner.args(limit.toString()) else owner.args(term, limit.toString())
        val sql = """
            SELECT id, term, fetchedAt, CASE WHEN length(CAST(payloadJson AS BLOB)) <= ${SchedulePayload.MAX_BYTES / 2}
                THEN payloadJson END
            FROM course_cache WHERE ${SchoolAccountId.WHERE}$clause ORDER BY id LIMIT ?
        """.trimIndent()
        return db.rawQuery(sql, args).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val payload = if (!cursor.isNull(3)) cursor.getString(3) else {
                        db.compileStatement(
                            "SELECT payloadJson FROM course_cache WHERE ${SchoolAccountId.WHERE} AND id = ? " +
                                "AND length(CAST(payloadJson AS BLOB)) <= ?",
                        ).use { statement ->
                            statement.bindLong(1, owner.accountId)
                            statement.bindString(2, owner.school.value)
                            statement.bindLong(3, cursor.getLong(0))
                            statement.bindLong(4, 16L * SchedulePayload.MAX_BYTES)
                            statement.simpleQueryForString()
                                ?: throw android.database.sqlite.SQLiteException("旧课表过大，请刷新后重试")
                        }
                    }
                    add(CourseCacheRow(owner, cursor.getString(1), cursor.getLong(2), payload))
                }
            }
        }
    }

    @Synchronized
    internal fun clearCourseCache(owner: SchoolAccountId) {
        if (owner.accountId < 0L) return
        writableDatabase.delete("course_cache", SchoolAccountId.WHERE, owner.args())
        CampusDataChanges.notifyChanged()
    }

    // ---------------- account ----------------

    @Synchronized
    fun upsertAccount(studentNo: String, name: String): Long {
        if (studentNo.isBlank()) return -1L
        val db = writableDatabase
        val values = ContentValues().apply {
            put("studentNo", studentNo)
            put("name", name)
        }
        val existing = findAccount(studentNo)
        return if (existing != null) {
            if (existing.name != name) db.update("account", values, "id = ?", arrayOf(existing.id.toString()))
            existing.id
        } else {
            db.insert("account", null, values)
        }
    }

    @Synchronized
    fun findAccount(studentNo: String): Account? {
        if (studentNo.isBlank()) return null
        return readableDatabase.query(
            "account", arrayOf("id", "studentNo", "name"), "studentNo = ?", arrayOf(studentNo),
            null, null, null,
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                Account(id = cursor.getLong(0), studentNo = cursor.getString(1), name = cursor.getString(2))
            } else {
                null
            }
        }
    }

    // ---------------- elec_reading ----------------

    /** Only a single matching owner can inherit the old device-wide room preference. */
    @Synchronized
    internal fun electricityOwners(room: String): Set<String> = readableDatabase.rawQuery(
        """
        SELECT a.studentNo FROM account a
        WHERE EXISTS (SELECT 1 FROM elec_reading e WHERE e.accountId = a.id AND e.roomId = ?)
        LIMIT 2
        """.trimIndent(), arrayOf(room),
    ).use { cursor ->
        buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }

    /** 去重写入：唯一键冲突时 REPLACE（同一天修正值会覆盖） */
    @Synchronized
    fun upsertElecReadings(accountId: Long, readings: List<ElecReading>): Int {
        if (accountId < 0L || readings.isEmpty()) return 0
        var written = 0
        writeTransaction { db ->
            readings.forEach { reading ->
                if (reading.date < ElectricityHistory.firstDateKey) return@forEach
                val previous = if (reading.yesterdayUsage < 0 || reading.balance == null) {
                    db.query(
                        "elec_reading", arrayOf("usage", "balance"),
                        "accountId = ? AND roomId = ? AND date = ?",
                        arrayOf(accountId.toString(), reading.roomId, reading.date),
                        null, null, null,
                    ).use { cursor ->
                        if (cursor.moveToFirst()) cursor.getDouble(0) to
                            (if (cursor.isNull(1)) null else cursor.getDouble(1))
                        else null
                    }
                } else null
                val values = ContentValues().apply {
                    put("accountId", accountId)
                    put("roomId", reading.roomId)
                    put("date", reading.date)
                    put("usage", if (reading.yesterdayUsage < 0) previous?.first ?: reading.yesterdayUsage else reading.yesterdayUsage)
                    put("balance", reading.balance ?: previous?.second)
                }
                val rowId = db.insertWithOnConflict(
                    "elec_reading", null, values, SQLiteDatabase.CONFLICT_REPLACE,
                )
                if (rowId >= 0L) written++
            }
        }
        if (written > 0) CampusDataChanges.notifyChanged()
        return written
    }

    @Synchronized
    fun elecReadings(accountId: Long, roomId: String, fromDate: String, toDate: String): List<ElecReading> {
        if (accountId < 0L) return emptyList()
        return readableDatabase.query(
            "elec_reading",
            arrayOf("roomId", "date", "usage", "balance"),
            "accountId = ? AND roomId = ? AND date >= ? AND date <= ?",
            arrayOf(accountId.toString(), roomId, maxOf(fromDate, ElectricityHistory.firstDateKey), toDate),
            null, null, "date ASC",
        ).use { cursor -> cursor.mapReadings() }
    }

    @Synchronized
    fun latestElecReading(accountId: Long, roomId: String, toDate: String): ElecReading? {
        if (accountId < 0L) return null
        return readableDatabase.query(
            "elec_reading", arrayOf("roomId", "date", "usage", "balance"),
            "accountId = ? AND roomId = ? AND date BETWEEN ? AND ? AND balance IS NOT NULL",
            arrayOf(accountId.toString(), roomId, ElectricityHistory.firstDateKey, toDate),
            null, null, "date DESC", "1",
        ).use { cursor -> cursor.mapReadings().firstOrNull() }
    }

    private fun Cursor.mapReadings(): List<ElecReading> {
        val result = ArrayList<ElecReading>(count)
        while (moveToNext()) {
            result.add(
                ElecReading(
                    roomId = getString(0),
                    date = getString(1),
                    yesterdayUsage = getDouble(2),
                    balance = if (isNull(3)) null else getDouble(3),
                ),
            )
        }
        return result
    }

    // ---------------- card_tx ----------------

    /** 去重写入：冲突忽略（流水不可变） */
    @Synchronized
    fun insertCardTx(accountId: Long, transactions: List<CardTx>): Int {
        if (accountId < 0L || transactions.isEmpty()) return 0
        var written = 0
        writeTransaction { db ->
            transactions.forEach { tx ->
                val values = ContentValues().apply {
                    put("accountId", accountId)
                    put("txId", tx.txId)
                    put("time", tx.time)
                    put("merchant", tx.merchant)
                    put("amount", tx.amount)
                    put("type", tx.type)
                }
                val rowId = db.insertWithOnConflict(
                    "card_tx", null, values, SQLiteDatabase.CONFLICT_IGNORE,
                )
                if (rowId >= 0L) written++
            }
        }
        return written
    }

    @Synchronized
    fun cardTransactions(
        accountId: Long, fromTime: String, toTime: String, limit: Int = Int.MAX_VALUE,
    ): List<CardTx> = readCardRows(accountId, fromTime, toTime, limit, null).first

    private fun readCardRows(
        accountId: Long, fromTime: String, toTime: String, limit: Int, after: CardCursor?,
    ): Pair<List<CardTx>, Long> {
        if (accountId < 0L || limit <= 0) return emptyList<CardTx>() to 0L
        // Bound the time index first. Within the same minute keep going in descending row-id order.
        val args = arrayOf(accountId.toString(), fromTime, after?.time ?: toTime)
        return readableDatabase.query(
            "card_tx",
            arrayOf("txId", "time", "merchant", "amount", "type", "id"),
            "accountId = ? AND time >= ? AND time <= ?" +
                if (after == null) "" else " AND (time < ? OR id < ?)",
            if (after == null) args else args + arrayOf(after.time, after.rowId.toString()),
            null, null, "time DESC, id DESC", limit.toString(),
        ).use { cursor ->
            val result = ArrayList<CardTx>(cursor.count)
            var lastId = 0L
            while (cursor.moveToNext()) {
                lastId = cursor.getLong(5)
                result.add(
                    CardTx(
                        txId = cursor.getString(0),
                        time = cursor.getString(1),
                        merchant = cursor.getString(2),
                        amount = cursor.getDouble(3),
                        type = cursor.getString(4),
                    ),
                )
            }
            result to lastId
        }
    }

    /** Only valid for the original account, date window and immutable set of transactions. */
    class CardCursor internal constructor(
        internal val accountId: Long, internal val from: String, internal val to: String,
        internal val revision: Long, internal val time: String, internal val rowId: Long,
        internal val shown: Int, internal val total: Int, internal val spend: Double, internal val recharge: Double,
    ) {
        internal fun matches(account: Long, start: String, end: String, version: Long, limit: Int) =
            accountId == account && from == start && to == end && revision == version && shown < limit
    }

    internal data class CardPage(
        val rows: List<CardTx>, val total: Int, val spend: Double, val recharge: Double,
        val append: Boolean, val next: CardCursor?,
    )

    @Synchronized
    internal fun cardPage(accountId: Long, from: String, to: String, limit: Int, previous: CardCursor? = null): CardPage {
        // Inserts (including backup merges) are the only mutations of card_tx. MAX(id) uses the rowid index.
        val revision = readableDatabase.rawQuery("SELECT MAX(id) FROM card_tx", null).use {
            check(it.moveToFirst())
            it.getLong(0)
        }
        val after = previous?.takeIf { it.matches(accountId, from, to, revision, limit) }
        val shown = after?.shown ?: 0
        val (rows, lastId) = readCardRows(accountId, from, to, limit - shown, after)
        fun page(total: Int, spend: Double, recharge: Double): CardPage {
            val count = shown + rows.size
            val next = if (count >= total || rows.isEmpty()) null else CardCursor(
                accountId, from, to, revision, rows.last().time, lastId, count, total, spend, recharge,
            )
            return CardPage(rows, total, spend, recharge, after != null, next)
        }
        if (after != null) return page(after.total, after.spend, after.recharge)
        return readableDatabase.rawQuery(
            """
            SELECT COUNT(*), TOTAL(CASE WHEN $SPEND THEN amount END),
                   TOTAL(CASE WHEN type = '充值' THEN -amount END)
            FROM card_tx WHERE accountId = ? AND time BETWEEN ? AND ?
            """.trimIndent(),
            arrayOf(accountId.toString(), from, to),
        ).use {
            check(it.moveToFirst())
            page(it.getInt(0), it.getDouble(1), it.getDouble(2))
        }
    }

    internal data class CardStats(
        val count: Int,
        val today: Double,
        val week: Double = 0.0,
        val month: Double = 0.0,
        val year: Double = 0.0,
        val total: Double = 0.0,
        val earliest: String = "",
        val merchants: List<Pair<String, Double>> = emptyList(),
        /** True when any transaction exists for the account (overview mode does not count rows). */
        val hasAny: Boolean = count > 0,
    )

    /**
     * Overview reads at most the current month and week. It never counts all rows
     * or builds history aggregates. Other callers receive the complete summary.
     */
    @Synchronized
    internal fun cardStats(accountId: Long, day: LocalDate, overview: Boolean): CardStats {
        val id = accountId.toString()
        val db = readableDatabase
        if (overview) {
            // One bounded scan, including a week that starts in the previous month.
            val monday = day.with(DayOfWeek.MONDAY)
            val month = day.withDayOfMonth(1)
            return db.rawQuery(
                """
                SELECT EXISTS(SELECT 1 FROM card_tx WHERE accountId = ?),
                       TOTAL(CASE WHEN time >= ? THEN amount END),
                       TOTAL(CASE WHEN time >= ? THEN amount END),
                       TOTAL(CASE WHEN time >= ? THEN amount END)
                FROM card_tx WHERE accountId = ? AND time >= ? AND time < ? AND $SPEND
                """.trimIndent(),
                arrayOf(id, day.toString(), monday.toString(), month.toString(), id,
                    minOf(monday, month).toString(), day.plusDays(1).toString()),
            ).use {
                check(it.moveToFirst())
                CardStats(count = 0, today = it.getDouble(1), week = it.getDouble(2),
                    month = it.getDouble(3), hasAny = it.getInt(0) != 0)
            }
        }
        val tomorrow = day.plusDays(1).toString()
        val merchants = db.rawQuery(
            """
            SELECT merchant, SUM(amount) AS spent FROM card_tx WHERE accountId = ? AND $SPEND
            GROUP BY merchant ORDER BY spent DESC, MAX(time) DESC, merchant LIMIT 5
            """.trimIndent(),
            arrayOf(id),
        ).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getDouble(1)) }
        }
        return db.rawQuery(
            """
            SELECT COUNT(*), MIN(time),
                   TOTAL(CASE WHEN $SPEND AND time >= ? AND time < ? THEN amount END),
                   TOTAL(CASE WHEN $SPEND AND time >= ? AND time < ? THEN amount END),
                   TOTAL(CASE WHEN $SPEND AND time >= ? AND time < ? THEN amount END),
                   TOTAL(CASE WHEN $SPEND AND time >= ? AND time < ? THEN amount END),
                   TOTAL(CASE WHEN $SPEND THEN amount END)
            FROM card_tx WHERE accountId = ?
            """.trimIndent(),
            arrayOf(
                day.toString(), tomorrow, day.with(DayOfWeek.MONDAY).toString(), tomorrow,
                day.withDayOfMonth(1).toString(), tomorrow, day.withDayOfYear(1).toString(), tomorrow, id,
            ),
        ).use {
            check(it.moveToFirst())
            CardStats(
                count = it.getInt(0), earliest = it.getString(1).orEmpty(), today = it.getDouble(2),
                week = it.getDouble(3), month = it.getDouble(4), year = it.getDouble(5),
                total = it.getDouble(6), merchants = merchants,
            )
        }
    }

    // ---------------- balance_snapshot ----------------

    @Synchronized
    fun upsertBalanceSnapshots(accountId: Long, snapshots: List<BalanceSnapshot>): Int {
        if (accountId < 0L || snapshots.isEmpty()) return 0
        var written = 0
        writeTransaction { db ->
            snapshots.forEach { snapshot ->
                val values = ContentValues().apply {
                    put("accountId", accountId)
                    put("date", snapshot.date)
                    put("balance", snapshot.balance)
                }
                val rowId = db.insertWithOnConflict(
                    "balance_snapshot", null, values, SQLiteDatabase.CONFLICT_REPLACE,
                )
                if (rowId >= 0L) written++
            }
        }
        return written
    }

    @Synchronized
    fun balanceSnapshots(accountId: Long, fromDate: String): List<BalanceSnapshot> {
        if (accountId < 0L) return emptyList()
        return readableDatabase.query(
            "balance_snapshot", arrayOf("date", "balance"),
            "accountId = ? AND date >= ?", arrayOf(accountId.toString(), fromDate),
            null, null, "date ASC",
        ).use { cursor ->
            val result = ArrayList<BalanceSnapshot>(cursor.count)
            while (cursor.moveToNext()) {
                result.add(BalanceSnapshot(date = cursor.getString(0), balance = cursor.getDouble(1)))
            }
            result
        }
    }

    @Synchronized
    fun latestBalanceSnapshot(accountId: Long): BalanceSnapshot? {
        if (accountId < 0L) return null
        return readableDatabase.query(
            "balance_snapshot", arrayOf("date", "balance"),
            "accountId = ?", arrayOf(accountId.toString()), null, null, "date DESC", "1",
        ).use { cursor ->
            if (cursor.moveToFirst()) BalanceSnapshot(cursor.getString(0), cursor.getDouble(1)) else null
        }
    }

    companion object {
        private const val DB_NAME = "sdjupocket.db"
        private const val DB_VERSION = 9
    }
}

// Same definition as CardTx.isSpend().
private const val SPEND = "type <> '充值' AND amount > 0"
