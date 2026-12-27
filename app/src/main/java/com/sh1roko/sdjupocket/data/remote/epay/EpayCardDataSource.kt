package com.sh1roko.sdjupocket.data.remote.epay

import com.sh1roko.sdjupocket.data.model.Account
import com.sh1roko.sdjupocket.data.model.CardPayload
import com.sh1roko.sdjupocket.data.model.CardTx
import com.sh1roko.sdjupocket.data.model.DataSourceUnavailableException
import com.sh1roko.sdjupocket.data.model.EpayTransaction
import com.sh1roko.sdjupocket.data.remote.card.CardDataSource
import java.time.LocalDate
import kotlinx.coroutines.CancellationException

/** 真实数据源：epay 余额 + 交易流水（写库由 CardRepository 负责） */
class EpayCardDataSource(
    private val epayClient: EpayClient,
    private val session: EpaySession,
) : CardDataSource {

    override val pageSize: Int get() = EpayClient.TRANSACTIONS_PER_PAGE

    override suspend fun fetch(account: Account): CardPayload? {
        if (!session.isReady()) {
            android.util.Log.w("EpayCard", "session not ready")
            throw DataSourceUnavailableException("校园卡会话未建立")
        }
        val balance = epayClient.fetchBalance()
        // 这里只取最前面几页保证刷新够快；更早的流水由仓库在后台逐页补全
        val transactions = try {
            epayClient.fetchTransactions(2)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        return CardPayload(
            balance = balance.balance,
            updatedAt = LocalDate.now().toString(),
            transactions = transactions.orEmpty().map { it.toCardTx() },
            transactionsUpdated = transactions != null,
        )
    }

    override suspend fun fetchPage(page: Int): List<CardTx> {
        if (!session.isReady()) throw DataSourceUnavailableException("校园卡会话未建立")
        return epayClient.fetchTransactionPage(page).map { it.toCardTx() }
    }

    private fun EpayTransaction.toCardTx(): CardTx {
        val isoDate = date.replace('.', '-')
        val hhmm = if (time.length >= 4) time.substring(0, 2) + ":" + time.substring(2, 4) else "00:00"
        val isRecharge = type.contains("充值") || type.contains("转账")
        return CardTx(
            txId = billNo,
            time = isoDate + " " + hhmm,
            merchant = peer.ifBlank { type },
            // 消费记正数、充值记负数（CardRepository 聚合时排除充值）
            amount = if (isRecharge) -amount else amount,
            type = if (isRecharge) "充值" else "消费",
        )
    }
}
