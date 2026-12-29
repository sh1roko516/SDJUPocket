package com.sh1roko.sdjupocket.data.map

import com.sh1roko.sdjupocket.contracts.map.MapResource
import java.io.IOException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Only public layers for known campuses. The host owns the two download budgets. */
internal object MapAccess {
    private const val PLACES =
        "/cmips-server/situationalIntelligence/publicPoint/queryAllByTypeCodesCampusCode"
    private val basePaths = Campus.entries.map { "/cmgis-server/map/v2/data/geojson/${it.mapId}.geojson" }.toSet()
    private val placeParameters = setOf("campusCode", "isVector", "typeCodes")
    private val placeType = Regex("[0-9]{1,5}")

    fun checkedUrl(raw: String, limit: Int): HttpUrl {
        fun invalid(): Nothing = throw IOException("地图资源地址或大小限制无效")
        val url = raw.toHttpUrlOrNull() ?: invalid()
        if (!url.isHttps || url.host != "gis.sdju.edu.cn" || url.port != 443 ||
            url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null
        ) invalid()
        when (url.encodedPath) {
            in basePaths -> {
                if (limit != MapResource.Base.byteLimit || url.encodedQuery != "include_indoor=false") invalid()
            }
            PLACES -> {
                val campus = url.queryParameterValues("campusCode").singleOrNull()
                val types = url.queryParameterValues("typeCodes")
                if (limit != MapResource.Places.byteLimit || url.queryParameterNames != placeParameters ||
                    Campus.entries.none { it.mapId.toString() == campus } ||
                    url.queryParameterValues("isVector").singleOrNull() != "true" ||
                    types.size !in 1..128 || types.any { it == null || !placeType.matches(it) }
                ) invalid()
            }
            else -> invalid()
        }
        return url
    }
}
