package com.sh1roko.sdjupocket.data.remote.energy

import com.sh1roko.sdjupocket.data.model.Account
import com.sh1roko.sdjupocket.data.model.ElectricityPayload

/**
 * 宿舍用电数据源。
 *
 * TODO(接入)：真实数据在 电机一卡通 `https://xncard.sdju.edu.cn/openservice/miniprogram/...`（queryelecresult 等），
 * 需要 `sw-Authorization` token，而 token 只能由微信 `wx.login` code 换（/wechatauth/token），
 * 纯 Android 拿不到；后端（zhhq）又在 aTrust 后面且要二次认证。
 * 待方案确定后实现本接口即可（校内网直连 / aTrust WebVPN / 用户手动录入）。
 */
interface ElectricityDataSource {
    /** 拉取一批用电数据；返回 null 表示当前不可用（占位实现） */
    suspend fun fetch(account: Account): ElectricityPayload?
}

/** 占位实现：永远返回 null，页面显示「数据接入中」空态。 */
class UnavailableElectricityDataSource : ElectricityDataSource {
    override suspend fun fetch(account: Account): ElectricityPayload? = null
}
