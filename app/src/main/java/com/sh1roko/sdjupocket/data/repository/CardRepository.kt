package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.model.Account
import com.sh1roko.sdjupocket.data.model.CardTx
import com.sh1roko.sdjupocket.data.remote.card.CardDataSource
import com.sh1roko.sdjupocket.data.session.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 校园卡仓库：数据源（暂不可用）→ 本地 SQLite → 聚合本周/本月/本年/累计 + 常消费商户 Top N。
 */
class CardRepository(
    private val db: AppDatabase,
    private val dataSource: CardDataSource,
    private val sessionStore: SessionStore,
    private val sessionProvider: () -> SessionManager,
) {

    data class MerchantSpend(val merchant: String, val amount: Double)

    data class CardData(
        val available: Boolean = false,
        val balance: Double = 0.0,
        val updatedAt: String = "",
        val weekSpend: Double = 0.0,
        /** 今日消费（概览卡片用） */
        val todaySpend: Double = 0.0,
        val monthSpend: Double = 0.0,
        val yearSpend: Double = 0.0,
        val totalSpend: Double = 0.0,
        val topMerchants: List<MerchantSpend> = emptyList(),
        /** 最近流水（UI 展示） */
        val recentTransactions: List<CardTx> = emptyList(),
        val message: String? = null,
    )

    suspend fun load(forceRefresh: Boolean = false): CardData = withContext(Dispatchers.IO) {
        val generation = sessionStore.generation
        val account = resolveAccount()
            ?: return@withContext CardData(message = "未登录，无法读取校园卡数据")
        var remoteError: String? = null
        val hasLocal = db.latestBalanceSnapshot(account.id) != null ||
            db.allCardTransactions(account.id).isNotEmpty()
        // 首次进页面（本地没数据）也自动拉一次远端，不用手动点刷新
        if (forceRefresh || !hasLocal) {
            // aTrust/epay 会话过期 -> 静默续期（失败则保留本地缓存并给友好提示）
            runCatching { sessionProvider().ensure(SessionManager.Scope.EPAY) }
            val result = runCatching { dataSource.fetch(account) }
            val payload = result.getOrNull()
            if (payload != null && sessionStore.generation == generation && sessionStore.loginName == account.studentNo) {
                db.insertCardTx(account.id, payload.transactions)
                db.upsertBalanceSnapshots(
                    account.id,
                    listOf(com.sh1roko.sdjupocket.data.model.BalanceSnapshot(payload.updatedAt.take(10), payload.balance)),
                )
            } else {
                remoteError = ErrorMessages.friendly(result.exceptionOrNull())
            }
        }
        if (sessionStore.generation != generation || sessionStore.loginName != account.studentNo) {
            return@withContext CardData(message = "账号已更改，请刷新")
        }
        val latestSnapshot = db.latestBalanceSnapshot(account.id)
        val all = db.allCardTransactions(account.id)
        if (latestSnapshot == null && all.isEmpty()) {
            return@withContext CardData(
                message = remoteError ?: "校园卡数据获取失败，点右上角刷新重试",
            )
        }
        val today = LocalDate.now()
        val weekStart = today.with(DayOfWeek.MONDAY)
        val monthStart = today.withDayOfMonth(1)
        val yearStart = today.withDayOfYear(1)
        val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

        fun sumFrom(start: LocalDate): Double = all
            .filter { it.type != "充值" && it.amount > 0 }
            .filter { it.time >= start.format(formatter) + " 00:00" }
            .sumOf { it.amount }

        val topMerchants = all
            .filter { it.type != "充值" && it.amount > 0 }
            .groupBy { it.merchant }
            .map { (merchant, txs) -> MerchantSpend(merchant, txs.sumOf { it.amount }) }
            .sortedByDescending { it.amount }
            .take(5)

        CardData(
            available = true,
            balance = latestSnapshot?.balance ?: 0.0,
            updatedAt = latestSnapshot?.date.orEmpty(),
            weekSpend = sumFrom(weekStart),
            todaySpend = all
                .filter { it.type != "充值" && it.amount > 0 }
                .filter { it.time.startsWith(today.toString()) }
                .sumOf { it.amount },
            monthSpend = sumFrom(monthStart),
            yearSpend = sumFrom(yearStart),
            totalSpend = sumFrom(LocalDate.of(2000, 1, 1)),
            topMerchants = topMerchants,
            recentTransactions = all.take(10),
            message = remoteError,
        )
    }

    /** 调试用：写入示例数据（仅 debug 页面按钮调用） */
    suspend fun seedSampleData(): Int = withContext(Dispatchers.IO) {
        val account = resolveAccount() ?: return@withContext 0
        com.sh1roko.sdjupocket.data.local.db.SampleDataSeeder.seed(db, account.id)
    }

    private fun resolveAccount(): Account? {
        val studentNo = sessionStore.loginName
        if (studentNo.isBlank()) return null
        val name = sessionStore.userName
        val id = db.upsertAccount(studentNo, name)
        if (id < 0L) return null
        return db.findAccount(studentNo) ?: Account(id, studentNo, name)
    }
}
