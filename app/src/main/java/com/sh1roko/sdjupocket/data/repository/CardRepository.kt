package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.contracts.card.*
import com.sh1roko.sdjupocket.data.local.HistorySyncStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.model.Account
import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.CardPayload
import com.sh1roko.sdjupocket.data.model.CardTx
import com.sh1roko.sdjupocket.data.remote.card.CardDataSource
import com.sh1roko.sdjupocket.data.session.AccountOperation
import com.sh1roko.sdjupocket.data.session.SessionManager
import com.sh1roko.sdjupocket.data.session.startFor
import com.sh1roko.sdjupocket.features.card.CardHistoryBackfill
import com.sh1roko.sdjupocket.features.card.CardHistoryCursor
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Only an explicit recent statement result can change this flag. Empty statements are valid. */
internal class RecentCardSync(
    private val pending: (String) -> Boolean,
    private val save: (String, Boolean) -> Unit,
) {
    fun needsFetch(owner: String, force: Boolean, hasBalance: Boolean) = force || !hasBalance || pending(owner)

    fun record(owner: String, payload: CardPayload): Boolean {
        val retry = !payload.transactionsUpdated
        if (retry == pending(owner)) return false
        save(owner, retry)
        return true
    }

    fun annotate(owner: String, data: CardData): CardData =
        if (pending(owner)) data.copy(recentPending = true, message = "近期流水未同步，消费统计可能不完整") else data
}

/**
 * 校园卡仓库：数据源（epay）→ 本地 SQLite → 聚合本周/本月/本年/累计 + 常消费商户 Top N。
 *
 * 每次刷新只取余额和最前面几页流水；更早的流水由 [scheduleHistoryBackfill] 在后台逐页补全并全部留在本地，
 * 「累计」等统计因此以完整历史为准。
 */
class CardRepository internal constructor(
    private val db: AppDatabase,
    dataSource: () -> CardDataSource,
    private val sessionStore: SessionStore,
    private val historyStore: HistorySyncStore,
    private val modules: ModuleStore? = null,
    private val sessionProvider: () -> SessionManager,
) : CardLedger {
    // Capture once during graph creation. Delayed work from a previous graph must never
    // acquire the operation of a replacement login or a newly enabled module.
    private val operation = AccountOperation(sessionStore.accounts, modules, Builtin.Card)
    private val dataSource by lazy(dataSource)
    private val owner = sessionStore.loginName
    private val cursorOwner = Any()
    private class PageCursor(val owner: Any, val token: AppDatabase.CardCursor) : CardPageCursor

    private val _historyState = MutableStateFlow(HistoryState())
    override val historyState: StateFlow<HistoryState> = _historyState.asStateFlow()

    /** 余额、流水或最近一轮同步状态变化后，其他窗口据此重新读本地库。 */
    override val historyUpdates: StateFlow<Long> get() = db.cardChanges
    private var historyJob: Job? = null
    private val recent = RecentCardSync(historyStore::recentCardPending, historyStore::setRecentCardPending)

    private suspend fun <T> withCard(block: suspend CoroutineScope.() -> T): T = withContext(Dispatchers.IO) {
        operation.check(coroutineContext)
        block().also { operation.check(coroutineContext) }
    }

    override suspend fun synchronize(force: Boolean): CardRefresh? = withCard {
        val generation = operation.generation
        val account = operation.commit(coroutineContext) { resolveAccount() }
            ?: return@withCard CardRefresh("未登录，无法读取校园卡数据")
        var attempt: CardRefresh? = null
        val snapshot = db.latestBalanceSnapshot(account.id)
        if (recent.needsFetch(account.studentNo, force, hasBalance = snapshot != null)) {
            operation.check(coroutineContext)
            // aTrust/epay 会话过期 -> 静默续期（失败则保留本地缓存并给友好提示）
            val result = runCatching {
                sessionProvider().run(SessionManager.Scope.EPAY, generation) {
                    operation.check(coroutineContext)
                    if (!isCurrent(account, generation)) throw CancellationException("账号已更改")
                    dataSource.fetch()
                }
            }.onFailure { if (it is CancellationException) throw it }
            operation.check(coroutineContext)
            val payload = result.getOrNull()
            attempt = if (payload != null && isCurrent(account, generation)) {
                saveCardData(account, coroutineContext, payload, snapshot)
                CardRefresh()
            } else {
                CardRefresh(ErrorMessages.friendly(result.exceptionOrNull(), cached = snapshot != null)
                    ?: "校园卡服务不可用，请稍后刷新")
            }
        }
        if (sessionStore.generation != generation || sessionStore.loginName != account.studentNo) {
            throw CancellationException("账号已更改")
        }
        // 历史还没补齐时，每次读取都让后台任务继续取（会话失效会先静默续期）
        scheduleHistoryBackfill(account, coroutineContext)
        attempt
    }

    override suspend fun local(overview: Boolean): CardData = withCard {
        val account = db.findAccount(owner)
            ?: return@withCard CardData(message = "未登录，无法读取校园卡数据")
        aggregate(account, overview)
    }

    override suspend fun page(window: DateRange?, limit: Int, previous: CardPageCursor?): CardRows = withCard {
        val account = db.findAccount(owner)
            ?: return@withCard CardRows(emptyList(), CardTotals(), append = false, next = null)
        val cursor = (previous as? PageCursor)?.takeIf { it.owner === cursorOwner }?.token
        val page = db.cardPage(account.id, window?.fromTime.orEmpty(), window?.toTime ?: "9999-12-31 23:59", limit, cursor)
        CardRows(
            rows = page.rows,
            totals = CardTotals(page.spend, page.recharge, page.total),
            append = page.append,
            next = page.next?.let { PageCursor(cursorOwner, it) },
        )
    }

    private fun aggregate(account: Account, overview: Boolean): CardData {
        val revision = historyUpdates.value
        val today = cardToday()
        val latest = db.latestBalanceSnapshot(account.id)
        val stats = db.cardStats(account.id, today, overview)
        if (latest == null && !stats.hasAny) {
            return CardData(message = "校园卡数据获取失败，点右上角刷新重试", revision = revision, asOf = today)
        }
        val data = CardData(
            revision = revision, asOf = today,
            available = true, balance = latest?.balance, updatedAt = latest?.date.orEmpty(),
            todaySpend = stats.today, weekSpend = stats.week, monthSpend = stats.month,
            yearSpend = stats.year, totalSpend = stats.total,
            topMerchants = stats.merchants.map { MerchantSpend(it.first, it.second) },
            // Overview mode deliberately skips the full count and history aggregates.
            transactionCount = if (overview) 0 else stats.count,
            earliestTransaction = stats.earliest,
        )
        return recent.annotate(account.studentNo, data)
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
        modules?.current?.enabled(Builtin.Card) != false &&
            sessionStore.generation == generation && sessionStore.loginName == account.studentNo

    @Synchronized
    private fun saveCardData(
        account: Account, context: CoroutineContext, payload: CardPayload, previousBalance: BalanceSnapshot?,
    ) {
        if (!isCurrent(account, operation.generation)) return
        val restart = operation.commit(context) {
            val balance = BalanceSnapshot(payload.updatedAt.take(10), payload.balance)
            db.upsertBalanceSnapshots(account.id, listOf(balance))
            val rows = payload.transactions
            var restart = false
            var inserted = 0
            if (payload.transactionsUpdated && rows.isNotEmpty()) {
                val previous = historyCursor(account)
                inserted = db.insertCardTx(account.id, rows)
                val next = previous.afterRefresh(rows.size, inserted, dataSource.pageSize)
                restart = next != previous || inserted == rows.size
                if (restart) saveProgress(account, next)
            }
            val statusChanged = recent.record(account.studentNo, payload)
            if (inserted > 0 || statusChanged || previousBalance != balance) db.cardChanged()
            restart
        }
        if (restart) historyJob?.cancel()
    }

    private fun isHistoryComplete(account: Account): Boolean =
        historyCursor(account).isComplete || dataSource.pageSize <= 0

    /**
     * 在后台把历史流水逐页补齐。同一时间只跑一个任务；
     * 写入前核对账号和会话世代，换账号后旧任务直接结束，不会串数据。
     */
    private fun scheduleHistoryBackfill(account: Account, context: CoroutineContext) {
        val generation = operation.generation
        synchronized(this) {
            operation.check(context)
            if (!isCurrent(account, generation)) return
            if (historyJob?.isActive == true) return
            historyJob?.cancel()
            historyJob = null
            if (isHistoryComplete(account)) {
                _historyState.value = HistoryState(complete = true)
                return
            }
            val job = sessionStore.accounts.scope(generation).launch(start = CoroutineStart.LAZY) {
                val self = currentCoroutineContext()[Job]
                try {
                    operation.check(coroutineContext)
                    _historyState.value = HistoryState(backfilling = true)
                    backfillHistory(account)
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
            job.startFor(modules, Builtin.Card)
        }
    }

    private suspend fun backfillHistory(account: Account) {
        val generation = operation.generation
        val pageSize = dataSource.pageSize
        if (pageSize <= 0) return
        val context = currentCoroutineContext()
        fun checkSession() {
            operation.check(context)
            if (!isCurrent(account, generation)) throw CancellationException("账号已更改")
        }
        val backfill = CardHistoryBackfill<CardTx>(
            pageSize = pageSize,
            loadCursor = { historyCursor(account) },
            saveCursor = { cursor ->
                synchronized(this) {
                    checkSession()
                    operation.commit(context) { saveProgress(account, cursor) }
                }
            },
            fetchPage = { page ->
                // 每页之间稍作停顿，不对服务器连续密集请求
                delay(PAGE_INTERVAL_MILLIS)
                checkSession()
                sessionProvider().run(SessionManager.Scope.EPAY, generation) {
                    checkSession()
                    dataSource.fetchPage(page)
                }
            },
            store = { rows ->
                synchronized(this) {
                    checkSession()
                    operation.commit(context) {
                        db.insertCardTx(account.id, rows).also { if (it > 0) db.cardChanged() }
                    }
                }
            },
        )
        checkSession()
        if (!runCatching { sessionProvider().ensure(SessionManager.Scope.EPAY, generation) }.isSuccess) return
        var fetched = 0
        var retried = false
        while (isCurrent(account, generation) && fetched < MAX_PAGES_PER_JOB) {
            val outcome = backfill.run(maxPages = PAGES_PER_ROUND)
            checkSession()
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
        if (owner.isBlank()) return null
        val name = sessionStore.userName
        val id = db.upsertAccount(owner, name)
        if (id < 0L) return null
        return Account(id, owner, name)
    }

    private companion object {
        const val PAGE_INTERVAL_MILLIS = 200L
        /** 一轮最多取的页数；取满后由外层接着开下一轮，进度在每页之后都已保存 */
        const val PAGES_PER_ROUND = 100
        /** 一个后台任务取页数的总上限（约四万条），防止服务端异常时无限请求 */
        const val MAX_PAGES_PER_JOB = 2000
    }
}
