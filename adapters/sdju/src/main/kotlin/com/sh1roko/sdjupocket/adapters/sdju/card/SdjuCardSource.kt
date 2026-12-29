package com.sh1roko.sdjupocket.adapters.sdju.card

import com.sh1roko.sdjupocket.contracts.card.cardToday
import com.sh1roko.sdjupocket.data.model.CardPayload
import com.sh1roko.sdjupocket.data.model.CardTx
import com.sh1roko.sdjupocket.data.model.EpayTransaction
import com.sh1roko.sdjupocket.data.remote.card.CardDataSource
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

class SdjuCardSource(
    override val pageSize: Int,
    private val balance: suspend () -> Double,
    private val transactions: suspend (Int) -> List<EpayTransaction>,
    private val today: () -> LocalDate = ::cardToday,
) : CardDataSource {
    init { require(pageSize > 0) }

    override suspend fun fetch(): CardPayload {
        val amount = balance()
        val asOf = today()
        // Either recent page may fail. Keep the balance and mark the statement for retry.
        val rows = try {
            val first = fetchPage(1)
            if (first.size < pageSize) first else first + fetchPage(2)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            null
        }
        return CardPayload(
            balance = amount,
            updatedAt = asOf.toString(),
            transactions = rows.orEmpty(),
            transactionsUpdated = rows != null,
        )
    }

    override suspend fun fetchPage(page: Int): List<CardTx> {
        require(page > 0)
        currentCoroutineContext().ensureActive()
        return transactions(page).map { it.toCardTx() }
    }

    private fun EpayTransaction.toCardTx(): CardTx {
        val isoDate = date.replace('.', '-')
        val hhmm = if (time.length >= 4) time.substring(0, 2) + ":" + time.substring(2, 4) else "00:00"
        val isRecharge = type.contains("充值") || type.contains("转账")
        return CardTx(
            txId = billNo,
            time = isoDate + " " + hhmm,
            merchant = peer.ifBlank { type },
            // 消费记正数、充值记负数
            amount = if (isRecharge) -amount else amount,
            type = if (isRecharge) "充值" else "消费",
        )
    }
}
