package com.sh1roko.sdjupocket.contracts.card

import com.sh1roko.sdjupocket.data.model.CardTx
import kotlinx.coroutines.flow.StateFlow

/** The account service has no payment, credential or card-code operations. */
interface CardService {
    val historyState: StateFlow<HistoryState>
    val historyUpdates: StateFlow<Long>

    /** Overview reads the balance, date and daily, weekly and monthly spending, without scanning all history. */
    suspend fun load(forceRefresh: Boolean = false, overview: Boolean = false): CardData
    /** Local-only variant. No login, network access or backfill. */
    suspend fun localData(overview: Boolean = false): CardData
    suspend fun transactions(range: CardRange, limit: Int, previous: TransactionPage? = null): TransactionPage
}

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
    val recentPending: Boolean = false,
    /** Revision sampled before aggregation, so a racing write always triggers a reread. */
    val revision: Long = 0L,
    val asOf: java.time.LocalDate? = null,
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
    val days: List<CardDay> = rows.groupByDay(),
    val cursor: CardPageCursor? = null,
) {
    val hasMore: Boolean get() = total > rows.size
}

/** 历史流水补全的状态 */
data class HistoryState(
    val backfilling: Boolean = false,
    /** 本机保存的已经是服务端的全部历史 */
    val complete: Boolean = false,
)

/** The host alone interprets the keyset cursor and validates its account and ledger revision. */
interface CardPageCursor

class CardRows(
    val rows: List<CardTx>,
    val totals: CardTotals,
    val append: Boolean,
    val next: CardPageCursor?,
)

class CardRefresh(val error: String? = null)

/** A host-bound ledger. No caller can supply another student's account or raw SQL. */
interface CardLedger {
    val historyState: StateFlow<HistoryState>
    val historyUpdates: StateFlow<Long>
    /** Null means a current local balance was sufficient and no online request was made. */
    suspend fun synchronize(force: Boolean): CardRefresh?
    suspend fun local(overview: Boolean): CardData
    suspend fun page(window: DateRange?, limit: Int, previous: CardPageCursor?): CardRows
}
