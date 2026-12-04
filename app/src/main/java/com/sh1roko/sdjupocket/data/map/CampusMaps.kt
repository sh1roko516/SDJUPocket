package com.sh1roko.sdjupocket.data.map

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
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

    fun project(longitude: Double, latitude: Double): MapPoint {
        val metersPerDegree = 111_195.0
        return MapPoint(
            ((longitude - this.longitude) * metersPerDegree * cos(Math.toRadians(this.latitude))).toFloat(),
            ((this.latitude - latitude) * metersPerDegree).toFloat(),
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
    Grounds(true), Green(true), Water(true), Sports(true), Path(false), Road(false), Building(true),
}

internal data class CampusShape(val layer: MapLayer, val lines: List<List<MapPoint>>)
internal data class CampusLabel(val title: String, val position: MapPoint, val important: Boolean)
internal data class CampusMap(val bounds: CampusBounds, val shapes: List<CampusShape>, val labels: List<CampusLabel>)
internal data class CampusMapResult(val map: CampusMap, val savedOffline: Boolean)

/** Public campus data is isolated from campus account credentials and stored outside auto backup. */
internal class CampusMapStore(context: Context) {
    private val folder = File(context.noBackupFilesDir, "campus-maps")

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

        val request = Request.Builder()
            .url("https://gis.sdju.edu.cn/cmgis-server/map/v2/data/geojson/${campus.mapId}.geojson?include_indoor=false")
            .build()
        val bytes = client.newCall(request).execute().use { response ->
            val body = response.body
            if (!response.isSuccessful || body == null) throw IOException("地图下载失败")
            val source = body.source()
            if (source.request(MAX_MAP_BYTES + 1)) throw IOException("地图文件过大")
            source.readByteArray()
        }
        val map = parseCampusMap(campus, bytes)
        val saved = try {
            val output = file.startWrite()
            try {
                output.write(bytes)
                file.finishWrite(output)
            } catch (error: IOException) {
                file.failWrite(output)
                throw error
            }
            true
        } catch (_: IOException) {
            false
        }
        CampusMapResult(map, saved)
    }

    private companion object {
        const val MAX_MAP_BYTES = 8L * 1024 * 1024
        val client = OkHttpClient.Builder().callTimeout(24, TimeUnit.SECONDS).followRedirects(false).build()
    }
}

private fun parseCampusMap(campus: Campus, bytes: ByteArray): CampusMap {
    val root = JSONObject(bytes.toString(Charsets.UTF_8))
    if (root.optString("type") != "FeatureCollection") throw IOException("地图数据格式不受支持")
    val features = root.getJSONArray("features")
    val shapes = ArrayList<CampusShape>()
    val labels = ArrayList<CampusLabel>()
    for (index in 0 until features.length()) {
        val feature = features.optJSONObject(index) ?: continue
        val geometry = feature.optJSONObject("geometry") ?: continue
        val properties = feature.optJSONObject("properties") ?: continue
        val coordinates = geometry.optJSONArray("coordinates") ?: continue
        val type = geometry.optString("type")
        val label = properties.optString("name", "").substringBefore('（').substringBefore('(').trim()
        when (type) {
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
                            MapPoint(outline.map { it.x }.average().toFloat(), outline.map { it.y }.average().toFloat()),
                            important,
                        )
                    }
                }
            }
            "LineString", "MultiLineString" -> {
                val highway = properties.optString("highway", "")
                if (highway.isBlank()) continue
                val layer = if (highway in setOf("pedestrian", "steps", "path", "footway")) MapLayer.Path else MapLayer.Road
                val lines = (if (type == "LineString") listOf(coordinates) else coordinates.arrays())
                    .map { it.points(campus) }.filter { it.size >= 2 }
                if (lines.isNotEmpty()) shapes += CampusShape(layer, lines)
            }
        }
    }
    val points = shapes.asSequence().flatMap { it.lines.asSequence().flatten() }.toList()
    if (points.isEmpty() || shapes.none { it.layer == MapLayer.Building }) throw IOException("地图缺少校园建筑")
    val bounds = CampusBounds(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })
    if (bounds.width < 50 || bounds.height < 50 || bounds.distanceTo(MapPoint(0f, 0f)) > 1000f) {
        throw IOException("地图范围不匹配")
    }
    return CampusMap(bounds, shapes, labels.sortedByDescending { it.important }.distinctBy { it.title })
}

private fun areaLayer(properties: JSONObject): MapLayer? = when {
    properties.optString("polygon_category") == "building" || properties.has("building") -> MapLayer.Building
    properties.optString("natural") == "water" -> MapLayer.Water
    properties.optString("natural") in setOf("wood", "grassland", "scrub") -> MapLayer.Green
    properties.has("sport_category") -> MapLayer.Sports
    properties.optString("amenity") == "school" -> MapLayer.Grounds
    else -> null
}

private fun JSONArray.arrays(): List<JSONArray> = (0 until length()).mapNotNull(::optJSONArray)

private fun JSONArray.points(campus: Campus): List<MapPoint> = arrays().mapNotNull { coordinate ->
    val longitude = coordinate.optDouble(0)
    val latitude = coordinate.optDouble(1)
    if (longitude !in -180.0..180.0 || latitude !in -90.0..90.0) return@mapNotNull null
    campus.project(longitude, latitude).takeIf { it.x in -8000f..8000f && it.y in -8000f..8000f }
}
