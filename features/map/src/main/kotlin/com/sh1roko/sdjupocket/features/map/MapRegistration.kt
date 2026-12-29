package com.sh1roko.sdjupocket.features.map

import com.sh1roko.sdjupocket.platform.api.AccountReader

object MapRegistration {
    const val id = MapCapabilities.MODULE_ID
    const val title = "校园地图数据"
    const val description = "公共底图、地点图层与离线缓存"
    val reader = AccountReader(MapModule(), MapCapabilities.reader, "校园底图与地点")

    object View {
        const val id = "official.map.view"
        const val title = "校园地图"
        const val description = "校区切换、定位与离线底图"
        const val page = "campus"
        const val action = "open"
        const val position = 30
    }
}
