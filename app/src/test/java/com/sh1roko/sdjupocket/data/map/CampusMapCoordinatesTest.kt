package com.sh1roko.sdjupocket.data.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CampusMapCoordinatesTest {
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
