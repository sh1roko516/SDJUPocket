package com.sh1roko.sdjupocket.data.map

import java.io.IOException
import kotlin.math.hypot
import org.json.JSONArray
import org.json.JSONObject

// A short, malformed tree row can otherwise expand to millions of points before culling.
private const val MAX_TREE_SYMBOLS = 32_000

fun parseCampusMap(campus: Campus, bytes: ByteArray): CampusMap {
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
            "Point" -> if (properties.has("tree_catagory") && trees.size < MAX_TREE_SYMBOLS) {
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
                    lines.forEach { trees.appendTreeRow(it) }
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
                    val longest = lines.maxBy { line ->
                        var length = 0.0
                        for (i in 1 until line.size) {
                            val a = line[i - 1]
                            val b = line[i]
                            length += hypot(b.x - a.x, b.y - a.y)
                        }
                        length
                    }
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
private fun MutableList<MapPoint>.appendTreeRow(row: List<MapPoint>) {
    var nextTree = 4.5f
    for (i in 1 until row.size) {
        if (size >= MAX_TREE_SYMBOLS) return
        val start = row[i - 1]
        val end = row[i]
        val dx = end.x - start.x
        val dy = end.y - start.y
        val length = hypot(dx, dy)
        while (nextTree <= length && length > 0f && size < MAX_TREE_SYMBOLS) {
            add(MapPoint(start.x + dx * nextTree / length, start.y + dy * nextTree / length))
            nextTree += 9f
        }
        nextTree -= length
    }
}
