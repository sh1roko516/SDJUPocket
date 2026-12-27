package com.sh1roko.sdjupocket.data.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CampusMapCoordinatesTest {
    @Test
    fun closedBuildingRingsDoNotSkewLabelAndAllShapesContributeToBounds() {
        val bytes = """{"type":"FeatureCollection","features":[
          {"properties":{"building":"library","name":"图书馆"},"geometry":{"type":"Polygon","coordinates":[[
            [121.88,30.888],[121.882,30.888],[121.882,30.89],[121.88,30.89],[121.88,30.888]
          ]]}},
          {"properties":{"highway":"road"},"geometry":{"type":"LineString","coordinates":[
            [121.88,30.89],[121.883,30.891]
          ]}}
        ]}""".toByteArray()
        val campus = Campus.Lingang
        val map = parseCampusMap(campus, bytes)
        val center = campus.project(121.881, 30.889)
        assertEquals(center.x, map.labels.single().position.x, 0.01f)
        assertEquals(center.y, map.labels.single().position.y, 0.01f)
        val corner = campus.project(121.883, 30.891)
        assertEquals(corner.x, map.bounds.right, 0.01f)
        assertEquals(corner.y, map.bounds.top, 0.01f)
    }

    @Test
    fun projectionKeepsNorthUpAndUsesLocalMeters() {
        Campus.entries.forEach { campus ->
            assertEquals(MapPoint(0f, 0f), campus.project(campus.longitude, campus.latitude))
            val east = campus.project(campus.longitude + 0.001, campus.latitude)
            val north = campus.project(campus.longitude, campus.latitude + 0.001)
            assertTrue(east.x in 94f..97f)
            assertEquals(0f, east.y, 0.01f)
            assertEquals(0f, north.x, 0.01f)
            assertEquals(-111.195f, north.y, 0.01f)
        }
    }

    @Test
    fun switchingCampusProjectsSameFixOutsideTheOtherMap() {
        val bounds = CampusBounds(-600f, -600f, 600f, 600f)
        val lingang = Campus.Lingang
        assertEquals(0f, bounds.distanceTo(lingang.project(lingang.longitude, lingang.latitude)), 0.01f)
        val otherCampus = Campus.Minhang.project(lingang.longitude, lingang.latitude)
        assertTrue(bounds.distanceTo(otherCampus) > 45_000f)
    }
}
