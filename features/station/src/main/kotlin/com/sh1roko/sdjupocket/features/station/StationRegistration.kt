package com.sh1roko.sdjupocket.features.station

import com.sh1roko.sdjupocket.platform.api.AccountReader

object StationRegistration {
    const val id = StationCapabilities.MODULE_ID
    const val title = "驿站数据"
    const val description = "概览页的待取包裹件数"
    const val summary = "summary"
    val reader = AccountReader(StationModule(), StationCapabilities.reader, "待取包裹摘要")

    object View {
        const val id = "official.station.view"
        const val title = "菜鸟驿站"
        const val description = "身份码与待取包裹"
        const val page = "parcels"
        const val action = "open"
        const val position = 40
    }
}
