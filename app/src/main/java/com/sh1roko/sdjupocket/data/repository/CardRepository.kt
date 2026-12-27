package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.local.HistorySyncStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.model.Account
import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.CardTx
import com.sh1roko.sdjupocket.data.remote.card.CardDataSource
import com.sh1roko.sdjupocket.data.session.SessionManager
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 校园卡仓库：数据源（epay）→ 本地 SQLite → 聚合本周/本月/本年/累计 + 常消费商户 Top N。
 *
 * 每次刷新只取余额和最前面几页流水；更早的流水由 [scheduleHistoryBackfill] 在后台逐页补全并全部留在本地，
 * 「累计」等统计因此以完整历史为准。
 */
class CardRepository(
    private val db: AppDatabase,
    private val dataSource: CardDataSource,
    private val sessionStore: SessionStore,
    private val historyStore: HistorySyncStore,
    private val sessionProvider: () -> SessionManager,
) {

    data class MerchantSpend(val merchant: String, val amount: Double)

    data class CardData(
        val available: Boolean = false,
        val balance: Double? = null,
        val updatedAt: String = "",
        val weekSpend: Double = 0.0,
        /** 今日消费（概览卡片用） */
        val todaySpend: Double = 0.0,
        val monthSpend: Double = 0.0,
        val yearSpend: Double = 0.0,
        val totalSpend: Double = 0.0,
        val topMerchants: List<MerchantSpend> = emptyList(),
        /** 本机已保存的流水笔数 */
        val transactionCount: Int = 0,
        /** 最早一笔流水的时间（yyyy-MM-dd HH:mm）；没有流水时为空 */
        val earliestTransaction: String = "",
        val message: String? = null,
    )

    /** 某个时间范围内的流水和合计 */
    data class TransactionPage(
        val range: CardRange,
        /** 范围的文字说明，例如「12/1 - 12/6」；[CardRange.All] 为空 */
        val rangeTitle: String = "",
        /** 按时间倒序，最多显示到调用方给的条数 */
        val rows: List<CardTx> = emptyList(),
        /** 该范围内的总笔数 */
        val total: Int = 0,
        val totals: CardTotals = CardTotals(),
    ) {
        val hasMore: Boolean get() = total > rows.size
    }

    /** 历史流水补全的状态 */
    data class HistoryState(
        val backfilling: Boolean = false,
        /** 本机保存的已经是服务端的全部历史 */
        val complete: Boolean = false,
    )

    private val _historyState = MutableStateFlow(HistoryState())
    val historyState: StateFlow<HistoryState> = _historyState.asStateFlow()

    /** 每补进一批历史流水就加一；页面据此重新读本地库 */
    private val _historyUpdates = MutableStateFlow(0L)
    val historyUpdates: StateFlow<Long> = _historyUpdates.asStateFlow()
    private var historyJob: Job? = null
    private var historyOwner: Pair<Long, Long>? = null

    /**
     * Loads card data. With [overview] only availability, balance, update date, today's spend
     * and message are filled; history aggregates and transaction counts stay empty/zero.
     */
    suspend fun load(forceRefresh: Boolean = false, overview: Boolean = false): CardData = withContext(Dispatchers.IO) {
        val generation = sessionStore.generation
        val account = sessionStore.accounts.commit(generation) { resolveAccount() }
            ?: return@withContext CardData(message = "未登录，无法读取校园卡数据")
        var remoteError: String? = null
        val snapshot = db.latestBalanceSnapshot(account.id)
        if (forceRefresh || snapshot == null) {
            // aTrust/epay 会话过期 -> 静默续期（失败则保留本地缓存并给友好提示）
            val result = runCatching {
                sessionProvider().run(SessionManager.Scope.EPAY, generation) {
                    if (!isCurrent(account, generation)) throw CancellationException("账号已更改")
                    dataSource.fetch(account)
                }
            }
            val payload = result.getOrNull()
            if (payload != null && sessionStore.generation == generation && sessionStore.loginName == account.studentNo) {
                sessionStore.accounts.commit(generation) {
                    db.upsertBalanceSnapshots(
                        account.id,
                        listOf(BalanceSnapshot(payload.updatedAt.take(10), payload.balance)),
                    )
                }
                saveRecentTransactions(account, generation, payload.transactions)
            } else {
                remoteError = ErrorMessages.friendly(result.exceptionOrNull())
            }
        }
        if (sessionStore.generation != generation || sessionStore.loginName != account.studentNo) {
            return@withContext CardData(message = "账号已更改，请刷新")
        }
        // 历史还没补齐时，每次读取都让后台任务继续取（会话失效会先静默续期）
        scheduleHistoryBackfill(account, generation)
        val local = aggregate(account.id, overview)
        sessionStore.accounts.check(generation)
        local.copy(message = remoteError ?: local.message)
    }

    /** 只读本机已保存的数据，不发请求 */
    suspend fun localData(): CardData = withContext(Dispatchers.IO) {
        val generation = sessionStore.generation
        val account = db.findAccount(sessionStore.loginName)
            ?: return@withContext CardData(message = "未登录，无法读取校园卡数据")
        aggregate(account.id).also { sessionStore.accounts.check(generation) }
    }

    /** 某个时间范围内的流水（[CardRange.All] 为全部历史）与合计，最多带回 [limit] 条 */
    suspend fun transactions(range: CardRange, limit: Int): TransactionPage = withContext(Dispatchers.IO) {
        val generation = sessionStore.generation
        val account = db.findAccount(sessionStore.loginName)
            ?: return@withContext TransactionPage(range)
        val dates = range.resolve(LocalDate.now())
        val page = db.cardPage(account.id, dates?.fromTime.orEmpty(), dates?.toTime ?: "9999-12-31 23:59", limit)
        sessionStore.accounts.check(generation)
        TransactionPage(
            range = range, rangeTitle = dates?.title.orEmpty(), rows = page.rows, total = page.total,
            totals = CardTotals(page.spend, page.recharge, page.total),
        )
    }

    private fun aggregate(accountId: Long, overview: Boolean = false): CardData {
        val latest = db.latestBalanceSnapshot(accountId)
        val stats = db.cardStats(accountId, LocalDate.now(), overview)
        if (latest == null && !stats.hasAny) {
            return CardData(message = "校园卡数据获取失败，点右上角刷新重试")
        }
        return CardData(
            available = true, balance = latest?.balance, updatedAt = latest?.date.orEmpty(),
            todaySpend = stats.today, weekSpend = stats.week, monthSpend = stats.month,
            yearSpend = stats.year, totalSpend = stats.total,
            topMerchants = stats.merchants.map { MerchantSpend(it.first, it.second) },
            // Overview mode deliberately skips the full count and history aggregates.
            transactionCount = if (overview) 0 else stats.count,
            earliestTransaction = stats.earliest,
        )
    }

    private fun historyCursor(account: Account): CardHistoryCursor =
        historyStore.cardCursor(account.studentNo)?.let { CardHistoryCursor(it.errors, it.done, it.nextPage) }
            ?: CardHistoryCursor()

    private fun saveProgress(account: Account, cursor: CardHistoryCursor) {
        historyStore.saveCardCursor(
            account.studentNo, HistorySyncStore.CardCursor(cursor.errors, cursor.done, cursor.nextPage),
        )
    }

    private fun isCurrent(account: Account, generation: Long) =
        sessionStore.generation == generation && sessionStore.loginName == account.studentNo

    @Synchronized
    private fun saveRecentTransactions(account: Account, generation: Long, rows: List<CardTx>) {
        if (rows.isEmpty() || !isCurrent(account, generation)) return
        sessionStore.accounts.commit(generation) {
            val previous = historyCursor(account)
            val inserted = db.insertCardTx(account.id, rows)
            val next = previous.afterRefresh(rows.size, inserted, dataSource.pageSize)
            if (next != previous || inserted == rows.size) {
                historyJob?.cancel()
                saveProgress(account, next)
            }
            if (inserted > 0) _historyUpdates.value++
        }
    }

    private fun isHistoryComplete(account: Account): Boolean =
        dataSource.pageSize <= 0 || historyCursor(account).isComplete

    /**
     * 在后台把历史流水逐页补齐。同一时间只跑一个任务；
     * 写入前核对账号和会话世代，换账号后旧任务直接结束，不会串数据。
     */
    private fun scheduleHistoryBackfill(account: Account, generation: Long) {
        synchronized(this) {
            if (!isCurrent(account, generation)) return
            val owner = account.id to generation
            if (historyOwner == owner && historyJob?.isActive == true) return
            historyJob?.cancel()
            historyJob = null
            historyOwner = owner
            if (isHistoryComplete(account)) {
                _historyState.value = HistoryState(complete = true)
                return
            }
            _historyState.value = HistoryState(backfilling = true)
            val job = sessionStore.accounts.scope(generation).launch(start = CoroutineStart.LAZY) {
                val self = currentCoroutineContext()[Job]
                try {
                    backfillHistory(account, generation)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // 进度已保存；网络或会话问题留到下次读取时继续。
                } finally {
                    synchronized(this@CardRepository) {
                        if (historyJob === self) {
                            historyJob = null
                            _historyState.value = HistoryState(complete = isCurrent(account, generation) && isHistoryComplete(account))
                        }
                    }
                }
            }
            historyJob = job
            job.start()
        }
    }

    private suspend fun backfillHistory(account: Account, generation: Long) {
        val pageSize = dataSource.pageSize
        if (pageSize <= 0) return
        val context = currentCoroutineContext()
        fun checkSession() {
            context.ensureActive()
            if (!isCurrent(account, generation)) throw CancellationException("账号已更改")
        }
        val backfill = CardHistoryBackfill<CardTx>(
            pageSize = pageSize,
            loadCursor = { historyCursor(account) },
            saveCursor = { cursor ->
                synchronized(this) {
                    checkSession()
                    sessionStore.accounts.commit(generation) { saveProgress(account, cursor) }
                }
            },
            fetchPage = { page ->
                // 每页之间稍作停顿，不对服务器连续密集请求
                delay(PAGE_INTERVAL_MILLIS)
                sessionProvider().run(SessionManager.Scope.EPAY, generation) {
                    checkSession()
                    dataSource.fetchPage(page)
                }
            },
            store = { rows ->
                synchronized(this) {
                    checkSession()
                    sessionStore.accounts.commit(generation) {
                        db.insertCardTx(account.id, rows).also { if (it > 0) _historyUpdates.value++ }
                    }
                }
            },
        )
        if (!runCatching { sessionProvider().ensure(SessionManager.Scope.EPAY, generation) }.isSuccess) return
        var fetched = 0
        var retried = false
        while (isCurrent(account, generation) && fetched < MAX_PAGES_PER_JOB) {
            val outcome = backfill.run(maxPages = PAGES_PER_ROUND)
            fetched += PAGES_PER_ROUND
            // 取满了这一轮的页数说明还没到头，接着取
            if (outcome == CardHistoryBackfill.Outcome.LIMIT) continue
            // 会话中途失效：续期一次再试，其它失败留到下次
            if (outcome == CardHistoryBackfill.Outcome.FAILED && !retried &&
                runCatching { sessionProvider().ensure(SessionManager.Scope.EPAY, generation) }.isSuccess
            ) {
                retried = true
                continue
            }
            break
        }
    }

    private fun resolveAccount(): Account? {
        val studentNo = sessionStore.loginName
        if (studentNo.isBlank()) return null
        val name = sessionStore.userName
        val id = db.upsertAccount(studentNo, name)
        if (id < 0L) return null
        return Account(id, studentNo, name)
    }

    private companion object {
        const val PAGE_INTERVAL_MILLIS = 200L
        /** 一轮最多取的页数；取满后由外层接着开下一轮，进度在每页之后都已保存 */
        const val PAGES_PER_ROUND = 100
        /** 一个后台任务取页数的总上限（约四万条），防止服务端异常时无限请求 */
        const val MAX_PAGES_PER_JOB = 2000
    }
}
