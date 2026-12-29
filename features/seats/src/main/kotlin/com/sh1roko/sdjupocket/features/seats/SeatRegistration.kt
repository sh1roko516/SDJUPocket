package com.sh1roko.sdjupocket.features.seats

import com.sh1roko.sdjupocket.platform.api.AccountReader

object SeatRegistration {
    const val id = SeatCapabilities.MODULE_ID
    const val title = "座位预约数据"
    const val description = "开放日期、场地、空闲时段与个人预约记录"
    val reader = AccountReader(SeatModule(), SeatCapabilities.reader, "座位和研讨室查询")

    object View {
        const val id = "official.seats.view"
        const val title = "座位预约"
        const val description = "图书馆座位、研讨室与预约记录"
        const val page = "book"
        const val action = "open"
        const val position = 40
    }
}
