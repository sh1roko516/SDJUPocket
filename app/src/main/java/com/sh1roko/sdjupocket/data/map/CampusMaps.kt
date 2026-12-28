package com.sh1roko.sdjupocket.data.map

import android.content.Context
import com.sh1roko.sdjupocket.core.network.BoundedTransport
import com.sh1roko.sdjupocket.core.network.ResponseTooLarge
import com.sh1roko.sdjupocket.core.network.handleNetworkDenial
import android.net.ConnectivityManager
import android.util.AtomicFile
import com.sh1roko.sdjupocket.core.storage.replaceContents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.cos
import kotlin.math.hypot

internal enum class Campus(val title: String, val mapId: Int, val longitude: Double, val latitude: Double) {
    Lingang("临港校区", 1, 121.8811045, 30.8892744),
    Minhang("闵行校区", 2, 121.3950508, 31.0060441),
    ;

    private val longitudeScale = 111_195.0 * cos(Math.toRadians(latitude))

    fun project(longitude: Double, latitude: Double): MapPoint {
        return MapPoint(
            ((longitude - this.longitude) * longitudeScale).toFloat(),
            ((this.latitude - latitude) * 111_195.0).toFloat(),
        )
    }
}

internal data class MapPoint(val x: Float, val y: Float)

internal data class CampusBounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val center: MapPoint get() = MapPoint((left + right) / 2, (top + bottom) / 2)

    fun distanceTo(point: MapPoint): Float = hypot(
        point.x - point.x.coerceIn(left, right),
        point.y - point.y.coerceIn(top, bottom),
    )
}

internal enum class MapLayer(val filled: Boolean) {
    Grounds(true), Green(true), Water(true), Plaza(true), Parking(true), Track(true), Field(true),
    Steps(true), ParkingStall(true), Road(false), Path(false), Crossing(false), Building(true),
}

internal data class CampusShape(val layer: MapLayer, val lines: List<List<MapPoint>>)
internal data class CampusLabel(val title: String, val position: MapPoint, val important: Boolean, val road: Boolean = false)
internal enum class CampusPlaceKind { Food, Parking, Sport, Parcel, Market, Landmark, Service, Books }
internal data class CampusPlace(val title: String, val position: MapPoint, val kind: CampusPlaceKind)
internal data class CampusPlaceLayer(val places: List<CampusPlace>, val savedOffline: Boolean)
internal data class CampusMap(
    val bounds: CampusBounds,
    val shapes: List<CampusShape>,
    val labels: List<CampusLabel>,
    val trees: List<MapPoint>,
)
internal data class CampusMapResult(val map: CampusMap, val savedOffline: Boolean)

/** Public campus data is isolated from campus account credentials and stored outside auto backup. */
internal class CampusMapStore(context: Context) {
    private val folder = File(context.noBackupFilesDir, "campus-maps")
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    suspend fun load(campus: Campus): CampusMapResult = withContext(Dispatchers.IO) {
        val file = AtomicFile(File(folder, "zone-${campus.mapId}.geojson"))
        val cached = try {
            parseCampusMap(campus, file.readFully())
        } catch (_: IOException) {
            null
        } catch (_: JSONException) {
            null
        }
        if (cached != null) return@withContext CampusMapResult(cached, savedOffline = true)

        val bytes = download(
            "https://gis.sdju.edu.cn/cmgis-server/map/v2/data/geojson/${campus.mapId}.geojson?include_indoor=false",
            MAX_MAP_BYTES,
        )
        val map = parseCampusMap(campus, bytes)
        CampusMapResult(map, writeCache(file, bytes))
    }

    suspend fun loadPlaces(campus: Campus): CampusPlaceLayer? = withContext(Dispatchers.IO) {
        val file = AtomicFile(File(folder, "zone-${campus.mapId}-places.json"))
        val cached = try {
            JSONArray(file.readFully().toString(Charsets.UTF_8))
        } catch (_: IOException) {
            null
        } catch (_: JSONException) {
            null
        }
        if (cached != null) return@withContext CampusPlaceLayer(cached.arraysOfPlaces(campus), savedOffline = true)
        if (connectivity?.activeNetwork == null) return@withContext null

        val url = POI_URL.toHttpUrl().newBuilder()
            .addQueryParameter("campusCode", campus.mapId.toString())
            .addQueryParameter("isVector", "true")
            .apply { placeTypes.keys.forEach { addQueryParameter("typeCodes", it.toString()) } }
            .build()
        val root = JSONObject(download(url.toString(), 512 * 1024).toString(Charsets.UTF_8))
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
        val savedOffline = writeCache(file, normalized.toString().toByteArray(Charsets.UTF_8))
        CampusPlaceLayer(normalized.arraysOfPlaces(campus), savedOffline)
    }

    private suspend fun download(url: String, maxBytes: Int): ByteArray {
        val response = try {
            transport.fetch(Request.Builder().url(url).build(), maxBytes)
        } catch (_: ResponseTooLarge) {
            throw IOException("地图文件过大")
        }
        if (response.status !in 200..299) throw IOException("地图下载失败")
        return response.bytes
    }

    private fun writeCache(file: AtomicFile, bytes: ByteArray): Boolean =
        try {
            file.replaceContents { it.write(bytes) }
            true
        } catch (_: IOException) {
            false
        }

    private companion object {
        const val POI_URL =
            "https://gis.sdju.edu.cn/cmips-server/situationalIntelligence/publicPoint/queryAllByTypeCodesCampusCode"
        const val MAX_MAP_BYTES = 8 * 1024 * 1024
        val transport = BoundedTransport(
            OkHttpClient.Builder().handleNetworkDenial().callTimeout(24, TimeUnit.SECONDS).followRedirects(false).build(),
        )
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
    CampusPlace(name, campus.project(lon, lat), kind)
}

internal fun parseCampusMap(campus: Campus, bytes: ByteArray): CampusMap {
    val root = JSONObject(bytes.toString(Charsets.UTF_8))
    if (root.optString("type") != "FeatureCollection") throw IOException("地图数据格式不受支持")
    val features = root.getJSONArray("features")
    val shapes = ArrayList<CampusShape>()
    val labels = ArrayList<CampusLabel>()
    val trees = ArrayList<MapPoint>()
    for (index in 0 until features.length()) {
        val feature = features.optJSONObject(index) ?: continue
        val geometry = feature.optJSONObject("geometry") ?: continue
        val properties = feature.optJSONObject("properties") ?: continue
        val coordinates = geometry.optJSONArray("coordinates") ?: continue
        val type = geometry.optString("type")
        val label = properties.optString("name", "").substringBefore('（').substringBefore('(').trim()
        when (type) {
            "Point" -> if (properties.has("tree_catagory")) {
                coordinates.point(campus)?.let(trees::add)
            }
            "Polygon", "MultiPolygon" -> {
                val layer = areaLayer(properties) ?: continue
                val polygons = if (type == "Polygon") listOf(coordinates) else coordinates.arrays()
                for (polygon in polygons) {
                    val rings = polygon.arrays().map { it.points(campus) }.filter { it.size >= 3 }
                    val outline = rings.firstOrNull() ?: continue
                    shapes += CampusShape(layer, rings)
                    if (layer == MapLayer.Building && label.isNotBlank()) {
                        val important = properties.optString("building") in setOf("canteen", "gymnasium", "library", "administration", "part_entrance")
                        labels += CampusLabel(
                            label,
                            outline.labelCenter(),
                            important,
                        )
                    }
                }
            }
            "LineString", "MultiLineString" -> {
                val lines = (if (type == "LineString") listOf(coordinates) else coordinates.arrays())
                    .map { it.points(campus) }.filter { it.size >= 2 }
                if (lines.isEmpty()) continue
                if (properties.optString("natural") == "tree_row") {
                    lines.forEach { trees += it.treeRow() }
                }
                val highway = properties.optString("highway", "")
                if (highway.isBlank()) continue
                val layer = when {
                    label == "斑马线" -> MapLayer.Crossing
                    highway in setOf("steps", "path", "footway") || label == "人行虚线" -> MapLayer.Path
                    else -> MapLayer.Road
                }
                shapes += CampusShape(layer, lines)
                if (layer == MapLayer.Road && label.endsWith("路")) {
                    val longest = lines.maxBy { line -> line.zipWithNext().sumOf { (a, b) -> hypot(b.x - a.x, b.y - a.y).toDouble() } }
                    labels += CampusLabel(label, longest[longest.size / 2], important = false, road = true)
                }
            }
        }
    }
    if (shapes.none { it.layer == MapLayer.Building }) throw IOException("地图缺少校园建筑")
    var left = Float.POSITIVE_INFINITY
    var top = Float.POSITIVE_INFINITY
    var right = Float.NEGATIVE_INFINITY
    var bottom = Float.NEGATIVE_INFINITY
    for (shape in shapes) for (line in shape.lines) for (point in line) {
        left = minOf(left, point.x)
        top = minOf(top, point.y)
        right = maxOf(right, point.x)
        bottom = maxOf(bottom, point.y)
    }
    val bounds = CampusBounds(left, top, right, bottom)
    if (bounds.width < 50 || bounds.height < 50 || bounds.distanceTo(MapPoint(0f, 0f)) > 1000f) {
        throw IOException("地图范围不匹配")
    }
    return CampusMap(bounds, shapes, labels.sortedByDescending { it.important }.distinctBy { it.title }, trees)
}

private fun List<MapPoint>.labelCenter(): MapPoint {
    // GeoJSON repeats the first vertex at the end of a ring. Count it only once.
    val count = if (first() == last()) size - 1 else size
    var x = 0.0
    var y = 0.0
    for (i in 0 until count) {
        x += this[i].x
        y += this[i].y
    }
    return MapPoint((x / count).toFloat(), (y / count).toFloat())
}

private fun areaLayer(properties: JSONObject): MapLayer? = when {
    properties.optString("polygon_category") == "building" || properties.has("building") -> MapLayer.Building
    properties.optString("natural") == "water" || properties.optString("newid") == "22" -> MapLayer.Water
    properties.optString("natural") in setOf("wood", "grassland", "scrub") -> MapLayer.Green
    properties.optString("newid") == "24" -> MapLayer.Plaza
    properties.optString("parking:type") == "berth" -> MapLayer.ParkingStall
    properties.optString("newid") == "25" -> MapLayer.Parking
    properties.optString("newid") == "88" -> MapLayer.Steps
    properties.optString("sport_category") == "inner" -> MapLayer.Field
    properties.has("sport_category") -> MapLayer.Track
    properties.optString("amenity") == "school" -> MapLayer.Grounds
    else -> null
}

private fun JSONArray.arrays(): List<JSONArray> = (0 until length()).mapNotNull(::optJSONArray)

private fun JSONArray.points(campus: Campus): List<MapPoint> = buildList(length()) {
    for (i in 0 until length()) optJSONArray(i)?.point(campus)?.let { add(it) }
}

private fun JSONArray.point(campus: Campus): MapPoint? {
    val longitude = optDouble(0)
    val latitude = optDouble(1)
    if (longitude !in -180.0..180.0 || latitude !in -90.0..90.0) return null
    return campus.project(longitude, latitude).takeIf { it.x in -8000f..8000f && it.y in -8000f..8000f }
}

/** Cartographic tree symbols sampled along the service's tree-row geometry. */
private fun List<MapPoint>.treeRow(): List<MapPoint> = buildList {
    var nextTree = 4.5f
    for ((start, end) in this@treeRow.zipWithNext()) {
        val dx = end.x - start.x
        val dy = end.y - start.y
        val length = hypot(dx, dy)
        while (nextTree <= length && length > 0f) {
            add(MapPoint(start.x + dx * nextTree / length, start.y + dy * nextTree / length))
            nextTree += 9f
        }
        nextTree -= length
    }
}
