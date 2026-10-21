package com.sh1roko.sdjupocket.data.remote.epay

import com.sh1roko.sdjupocket.data.model.Account
import com.sh1roko.sdjupocket.data.model.CardPayload
import com.sh1roko.sdjupocket.data.model.CardTx
import com.sh1roko.sdjupocket.data.model.DataSourceUnavailableException
import com.sh1roko.sdjupocket.data.model.EpayTransaction
import com.sh1roko.sdjupocket.data.remote.card.CardDataSource
import java.time.LocalDate

/** 真实数据源：epay 余额 + 交易流水（写库由 CardRepository 负责） */
class EpayCardDataSource(
    private val epayClient: EpayClient,
    private val session: EpaySession,
) : CardDataSource {

    override suspend fun fetch(account: Account): CardPayload? {
        if (!session.isReady()) {
            android.util.Log.w("EpayCard", "session not ready")
            throw DataSourceUnavailableException("校园卡会话未建立，请退出后重新登录")
        }
        val balance = epayClient.fetchBalance()
        val transactions = runCatching { epayClient.fetchTransactions(2) }.getOrDefault(emptyList())
        return CardPayload(
            balance = balance.balance,
            updatedAt = LocalDate.now().toString(),
            transactions = transactions.map { it.toCardTx() },
        )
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
