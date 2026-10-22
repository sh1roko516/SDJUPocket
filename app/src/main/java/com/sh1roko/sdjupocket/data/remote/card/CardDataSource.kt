package com.sh1roko.sdjupocket.data.remote.card

import com.sh1roko.sdjupocket.data.model.Account
import com.sh1roko.sdjupocket.data.model.CardPayload

/**
 * 校园卡数据源。
 *
 * TODO(接入)：同上，电机一卡通 miniprogram（accountinfo / getbilldata）需要微信 token，epay 在 aTrust 后。
 */
interface CardDataSource {
    /** 拉取余额 + 流水；返回 null 表示当前不可用（占位实现） */
    suspend fun fetch(account: Account): CardPayload?
}

/** 占位实现：永远返回 null，页面显示「数据接入中」空态。 */
class UnavailableCardDataSource : CardDataSource {
    override suspend fun fetch(account: Account): CardPayload? = null
}
