package com.sh1roko.sdjupocket.data.remote.card

import com.sh1roko.sdjupocket.data.model.Account
import com.sh1roko.sdjupocket.data.model.CardPayload
import com.sh1roko.sdjupocket.data.model.CardTx

/**
 * 校园卡数据源。
 *
 * TODO(接入)：同上，电机一卡通 miniprogram（accountinfo / getbilldata）需要微信 token，epay 在 aTrust 后。
 */
interface CardDataSource {
    /** 拉取余额 + 最近几页流水；返回 null 表示当前不可用（占位实现） */
    suspend fun fetch(account: Account): CardPayload?

    /** 流水每页的条数；不支持分页的数据源为 0 */
    val pageSize: Int get() = 0

    /**
     * 流水的某一页（按时间倒序，每页 [pageSize] 条；不满一页就是最后一页）。
     * 仓库用它把历史流水补齐；不支持分页的数据源返回空列表。
     */
    suspend fun fetchPage(page: Int): List<CardTx> = emptyList()
}

/** 占位实现：永远返回 null，页面显示「数据接入中」空态。 */
class UnavailableCardDataSource : CardDataSource {
    override suspend fun fetch(account: Account): CardPayload? = null
}
