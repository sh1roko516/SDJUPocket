package com.sh1roko.sdjupocket.adapters.sdju.map

import com.sh1roko.sdjupocket.contracts.map.CampusMapSource
import com.sh1roko.sdjupocket.contracts.map.MapCampus
import com.sh1roko.sdjupocket.contracts.map.MapResource
import com.sh1roko.sdjupocket.data.map.Campus
import com.sh1roko.sdjupocket.data.map.CampusMap
import com.sh1roko.sdjupocket.data.map.CampusPlace
import com.sh1roko.sdjupocket.data.map.CampusPlaceKind
import com.sh1roko.sdjupocket.data.map.parseCampusMap
import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val POI_URL =
    "https://gis.sdju.edu.cn/cmips-server/situationalIntelligence/publicPoint/queryAllByTypeCodesCampusCode"

/** Only the two public GIS endpoints are used here. Neither requires a campus session. */
class SdjuMapSource(
    private val fetch: suspend (url: String, maxBytes: Int) -> ByteArray,
) : CampusMapSource {
    private fun MapCampus.sdju() = this as? Campus ?: throw IOException("校区与地图来源不匹配")

    override suspend fun download(campus: MapCampus, resource: MapResource): ByteArray = when (resource) {
        MapResource.Base -> fetch(
            "https://gis.sdju.edu.cn/cmgis-server/map/v2/data/geojson/${campus.sdju().mapId}.geojson?include_indoor=false",
            resource.byteLimit,
        )
        MapResource.Places -> downloadPlaces(campus.sdju())
    }

    override fun decodeMap(campus: MapCampus, bytes: ByteArray): CampusMap =
        json { parseCampusMap(campus.sdju(), bytes) }

    override fun decodePlaces(campus: MapCampus, bytes: ByteArray): List<CampusPlace> = json {
        val data = JSONArray(bytes.toString(Charsets.UTF_8))
        val places = data.arraysOfPlaces(campus.sdju())
        if (data.length() > 0 && places.isEmpty()) throw IOException("地点数据与校区不匹配")
        places
    }

    private suspend fun downloadPlaces(campus: Campus): ByteArray {
        val url = POI_URL.toHttpUrl().newBuilder()
            .addQueryParameter("campusCode", campus.mapId.toString())
            .addQueryParameter("isVector", "true")
            .apply { placeTypes.keys.forEach { addQueryParameter("typeCodes", it.toString()) } }
            .build()
        val bytes = fetch(url.toString(), MapResource.Places.byteLimit)
        return json { normalizePlaces(bytes) }
    }

    private fun normalizePlaces(bytes: ByteArray): ByteArray {
        val root = JSONObject(bytes.toString(Charsets.UTF_8))
        if (!root.optBoolean("status")) throw IOException("地点数据加载失败")
        val data = root.getJSONArray("data")
        val normalized = JSONArray()
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            val kind = placeTypes[item.optInt("typeCode")] ?: continue
            val title = item.optString("pointName").trim()
            val coordinate = item.optString("lngLatString").split(',', limit = 2)
            val lon = coordinate.getOrNull(0)?.toDoubleOrNull() ?: continue
            val lat = coordinate.getOrNull(1)?.toDoubleOrNull() ?: continue
            if (title.isBlank() || lon !in -180.0..180.0 || lat !in -90.0..90.0) continue
            normalized.put(JSONObject().put("name", title).put("lon", lon).put("lat", lat).put("kind", kind.name))
        }
        if (data.length() > 0 && normalized.length() == 0) throw IOException("地点数据格式不受支持")
        // Preserve the normalized zone-*-places.json used by earlier installations.
        return normalized.toString().toByteArray(Charsets.UTF_8)
    }

    private inline fun <T> json(parse: () -> T): T = try {
        parse()
    } catch (invalid: JSONException) {
        throw IOException("地图数据格式不受支持", invalid)
    }
}

private val placeTypes = mapOf(
    121 to CampusPlaceKind.Market, 122 to CampusPlaceKind.Market,
    125 to CampusPlaceKind.Food, 127 to CampusPlaceKind.Food, 128 to CampusPlaceKind.Food, 129 to CampusPlaceKind.Food,
    137 to CampusPlaceKind.Parking, 142 to CampusPlaceKind.Parking, 148 to CampusPlaceKind.Books,
    160 to CampusPlaceKind.Sport, 221 to CampusPlaceKind.Sport, 223 to CampusPlaceKind.Sport,
    225 to CampusPlaceKind.Sport, 230 to CampusPlaceKind.Sport,
    172 to CampusPlaceKind.Service, 173 to CampusPlaceKind.Service, 180 to CampusPlaceKind.Service,
    181 to CampusPlaceKind.Service, 186 to CampusPlaceKind.Parcel,
    205 to CampusPlaceKind.Landmark, 231 to CampusPlaceKind.Landmark,
)

private fun JSONArray.arraysOfPlaces(campus: Campus): List<CampusPlace> = (0 until length()).mapNotNull { i ->
    val point = optJSONObject(i) ?: return@mapNotNull null
    val kind = CampusPlaceKind.entries.find { it.name == point.optString("kind") } ?: return@mapNotNull null
    val lon = point.optDouble("lon")
    val lat = point.optDouble("lat")
    val name = point.optString("name").substringBefore('（').trim()
    if (name.isBlank() || lon !in -180.0..180.0 || lat !in -90.0..90.0) return@mapNotNull null
    val position = campus.project(lon, lat)
    if (position.x !in -8000f..8000f || position.y !in -8000f..8000f) return@mapNotNull null
    CampusPlace(name, position, kind)
}
