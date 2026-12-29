package com.sh1roko.sdjupocket.data.remote.epay

import com.sh1roko.sdjupocket.adapters.sdju.card.SdjuCardSource
import com.sh1roko.sdjupocket.data.model.DataSourceUnavailableException
import com.sh1roko.sdjupocket.data.remote.card.CardDataSource

/** Keep authenticated transport in the host. Do not pass the epay session to readers. */
class EpayCardDataSource(
    epayClient: EpayClient,
    session: EpaySession,
) : CardDataSource by SdjuCardSource(
    pageSize = EpayClient.TRANSACTIONS_PER_PAGE,
    balance = {
        if (!session.isReady()) throw DataSourceUnavailableException("校园卡会话未建立")
        epayClient.fetchBalance().balance
    },
    transactions = { page ->
        if (!session.isReady()) throw DataSourceUnavailableException("校园卡会话未建立")
        epayClient.fetchTransactionPage(page)
    },
)
