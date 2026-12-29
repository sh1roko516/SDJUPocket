package com.sh1roko.sdjupocket.features.card

import com.sh1roko.sdjupocket.platform.api.AccountReader

object CardRegistration {
    const val id = CardCapabilities.MODULE_ID
    const val title = "校园卡数据"
    const val description = "余额、消费统计和流水同步"
    const val balance = "balance"
    val reader = AccountReader(CardModule(), CardCapabilities.reader, "余额与消费流水")

    object View {
        const val id = "official.card.view"
        const val title = "校园卡"
        const val description = "余额与交易明细"
        const val page = "history"
        const val action = "open"
        const val position = 20
    }
}
