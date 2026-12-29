package com.sh1roko.sdjupocket.features.electricity

import com.sh1roko.sdjupocket.platform.api.AccountReader

object ElectricityRegistration {
    const val id = ElectricityCapabilities.MODULE_ID
    const val title = "宿舍用电数据"
    const val description = "剩余电量、用电历史、低电提醒与后台续期"
    const val balance = "balance"
    const val renew = "renew"
    val reader = AccountReader(ElectricityModule(), ElectricityCapabilities.reader, "房间电量查询")

    object View {
        const val id = "official.electricity.view"
        const val title = "宿舍用电"
        const val description = "剩余电量与用电趋势"
        const val page = "usage"
        const val action = "open"
        const val position = 10
    }
}
