package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.remote.energy.ElectricityDataSource
import com.sh1roko.sdjupocket.data.remote.epay.EpaySession
import com.sh1roko.sdjupocket.data.session.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 宿舍用电仓库：数据源（暂不可用）→ 本地 SQLite → 聚合出页面需要的所有序列。
 * 数据源不可用时仍会尝试读本地库（debug 示例数据也走这里），没有数据显示空态。
 */
class ElectricityRepository(
    private val db: AppDatabase,
    private val dataSource: ElectricityDataSource,
    private val sessionStore: SessionStore,
    private val epaySession: EpaySession,
    private val sessionProvider: () -> SessionManager,
) {

    /** 宿舍房间号（设置项，空串表示未填写） */
    val roomNo: String get() = epaySession.roomNo

    fun saveRoomNo(value: String) = epaySession.saveRoomNo(value)

    data class BarPoint(val label: String, val value: Float)

    data class ElectricityData(
        val available: Boolean = false,
        val roomId: String = "",
        val remainingKwh: Double = 0.0,
        /** 按近 7 天平均用量估算还能用几天 */
        val estimatedDays: Double? = null,
        val yesterdayUsage: Double? = null,
        val yesterdayCost: Double? = null,
        val todayUsage: Double? = null,
        /** 日/周/月三档柱状图（数据在本地先算好，UI 直接切） */
        val dailySeries: List<BarPoint> = emptyList(),
        val weeklySeries: List<BarPoint> = emptyList(),
        val monthlySeries: List<BarPoint> = emptyList(),
        /** 当月热力图：dayOfMonth -> 用电量 */
        val monthHeatmap: Map<Int, Double> = emptyMap(),
        val heatmapMonthLabel: String = "",
        /** 近 90 天余额快照（UI 里按 7/30/90 过滤） */
        val balanceSeries: List<BalanceSnapshot> = emptyList(),
        val updatedAt: String = "",
        val message: String? = null,
        val pricePerKwh: Double = DEFAULT_PRICE_PER_KWH,
    )

    suspend fun load(forceRefresh: Boolean = false): ElectricityData = withContext(Dispatchers.IO) {
        val account = resolveAccount()
            ?: return@withContext ElectricityData(message = "未登录，无法读取用电数据")
        var remoteError: String? = null
        val hasLocal = db.latestElecReading(account.id) != null
        // 首次进页面（本地没数据）也自动拉一次远端，不用手动点刷新
        if (forceRefresh || !hasLocal) {
            // 会话过期 -> 静默续期；失败时继续读本地库
            runCatching { sessionProvider().ensure(SessionManager.Scope.EPAY) }
            val result = runCatching { dataSource.fetch(account) }
            val payload = result.getOrNull()
            if (payload != null) {
                db.upsertElecReadings(account.id, payload.readings)
                db.upsertBalanceSnapshots(
                    account.id,
                    listOf(BalanceSnapshot(payload.snapshotDate, payload.balance)),
                )
            } else {
                remoteError = ErrorMessages.friendly(result.exceptionOrNull())
            }
        }
        val today = LocalDate.now()
        val readings = db.elecReadings(account.id, today.minusDays(400).toString(), today.toString())
        val snapshots = db.balanceSnapshots(account.id, today.minusDays(90).toString())
        val latest = db.latestElecReading(account.id)
        if (latest == null || readings.isEmpty()) {
            val message = when {
                epaySession.roomNo.isBlank() -> "请先填写宿舍房间号（顶部输入框），再点刷新"
                remoteError != null -> remoteError
                else -> "暂无用电数据，点右上角刷新试试"
            }
            return@withContext ElectricityData(roomId = epaySession.roomNo, message = message)
        }

        // usage = -1 表示数据源只给了余额（epay 只返回剩余电量），用相邻两天余额差反推当日用量
        val usageByDate = effectiveUsages(readings)
        val byDate = readings.associateBy { it.date }
        val yesterday = today.minusDays(1).toString()
        val yesterdayUsage = usageByDate[yesterday]
        val todayUsage = usageByDate[today.toString()]
        val last7 = (0 until 7).mapNotNull { offset -> usageByDate[today.minusDays(offset.toLong()).toString()] }
        val avg7 = if (last7.isEmpty()) 0.0 else last7.average()
        val estimatedDays = if (avg7 > 0.0) latest.balance / avg7 else null

        ElectricityData(
            available = true,
            roomId = latest.roomId,
            remainingKwh = latest.balance,
            estimatedDays = estimatedDays,
            yesterdayUsage = yesterdayUsage,
            yesterdayCost = yesterdayUsage?.times(DEFAULT_PRICE_PER_KWH),
            todayUsage = todayUsage,
            dailySeries = buildDailySeries(usageByDate, today),
            weeklySeries = buildWeeklySeries(usageByDate, today),
            monthlySeries = buildMonthlySeries(usageByDate, today),
            monthHeatmap = buildHeatmap(usageByDate, today),
            heatmapMonthLabel = today.format(DateTimeFormatter.ofPattern("yyyy 年 M 月", Locale.CHINA)),
            balanceSeries = snapshots,
            updatedAt = latest.date,
            message = if (usageByDate.values.all { it <= 0.0 } && remoteError == null) {
                "已获取剩余电量；日用量需要连续两天的数据才能推算"
            } else {
                remoteError
            },
        )
    }

    /** 调试用：清空本地库（验证空态/重置示例） */
    suspend fun clearLocalData() = withContext(Dispatchers.IO) { db.clearAll() }

    /** 调试用：写入示例数据（仅 debug 页面按钮调用） */
    suspend fun seedSampleData(): Int = withContext(Dispatchers.IO) {
        val account = resolveAccount() ?: return@withContext 0
        com.sh1roko.sdjupocket.data.local.db.SampleDataSeeder.seed(db, account.id)
    }

    private fun resolveAccount(): com.sh1roko.sdjupocket.data.model.Account? {
        val studentNo = sessionStore.loginName
        if (studentNo.isBlank()) return null
        val name = sessionStore.userName
        val id = db.upsertAccount(studentNo, name)
        if (id < 0L) return null
        return db.findAccount(studentNo) ?: com.sh1roko.sdjupocket.data.model.Account(id, studentNo, name)
    }

    /** 相邻两天余额差 = 前一日用量；数据源显式给 usage(>=0) 时优先用显式值 */
    private fun effectiveUsages(readings: List<ElecReading>): Map<String, Double> {
        val sorted = readings.sortedBy { it.date }
        val result = LinkedHashMap<String, Double>(sorted.size)
        var previous: ElecReading? = null
        for (reading in sorted) {
            val explicit = reading.usage
            val usage = if (explicit >= 0.0) {
                explicit
            } else {
                val prev = previous
                if (prev != null && prev.balance >= reading.balance) prev.balance - reading.balance else 0.0
            }
            result[reading.date] = usage
            previous = reading
        }
        return result
    }

    private fun buildDailySeries(usageByDate: Map<String, Double>, today: LocalDate): List<BarPoint> {
        val formatter = DateTimeFormatter.ofPattern("M/d")
        return (13 downTo 0).map { offset ->
            val date = today.minusDays(offset.toLong())
            BarPoint(
                label = date.format(formatter),
                value = (usageByDate[date.toString()] ?: 0.0).toFloat(),
            )
        }
    }

    private fun buildWeeklySeries(usageByDate: Map<String, Double>, today: LocalDate): List<BarPoint> {
        val thisMonday = today.with(DayOfWeek.MONDAY)
        return (7 downTo 0).map { weekOffset ->
            val monday = thisMonday.minusWeeks(weekOffset.toLong())
            var sum = 0.0
            for (day in 0 until 7) {
                val key = monday.plusDays(day.toLong()).toString()
                sum += usageByDate[key] ?: 0.0
            }
            BarPoint(label = monday.format(DateTimeFormatter.ofPattern("M/d")), value = sum.toFloat())
        }
    }

    private fun buildMonthlySeries(usageByDate: Map<String, Double>, today: LocalDate): List<BarPoint> {
        return (5 downTo 0).map { monthOffset ->
            val month = today.minusMonths(monthOffset.toLong())
            val prefix = month.format(DateTimeFormatter.ofPattern("yyyy-MM"))
            val sum = usageByDate.entries.filter { it.key.startsWith(prefix) }.sumOf { it.value }
            BarPoint(label = month.format(DateTimeFormatter.ofPattern("M月")), value = sum.toFloat())
        }
    }

    private fun buildHeatmap(usageByDate: Map<String, Double>, today: LocalDate): Map<Int, Double> {
        val prefix = today.format(DateTimeFormatter.ofPattern("yyyy-MM"))
        return usageByDate.entries
            .filter { it.key.startsWith(prefix) }
            .associate { entry -> entry.key.takeLast(2).toInt() to entry.value }
    }

    companion object {
        /** 电价（元/度）。TODO：后续从设置页读取（SettingsStore 由 more-settings 负责） */
        const val DEFAULT_PRICE_PER_KWH = 0.6
    }
}
