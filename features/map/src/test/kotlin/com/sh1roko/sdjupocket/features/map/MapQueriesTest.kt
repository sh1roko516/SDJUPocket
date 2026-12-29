package com.sh1roko.sdjupocket.features.map

import com.sh1roko.sdjupocket.contracts.map.CampusMapCache
import com.sh1roko.sdjupocket.contracts.map.CampusMapSource
import com.sh1roko.sdjupocket.contracts.map.MapCampus
import com.sh1roko.sdjupocket.contracts.map.MapResource
import com.sh1roko.sdjupocket.data.map.CampusBounds
import com.sh1roko.sdjupocket.data.map.CampusMap
import com.sh1roko.sdjupocket.data.map.CampusPlace
import com.sh1roko.sdjupocket.data.map.CampusPlaceKind
import com.sh1roko.sdjupocket.data.map.MapPoint
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MapQueriesTest {
    private data class Campus(override val mapId: Int) : MapCampus
    private val files = mutableMapOf<Pair<Int, MapResource>, ByteArray>()
    private val cache = object : CampusMapCache {
        override fun read(campus: MapCampus, resource: MapResource) =
            files[campus.mapId to resource] ?: throw IOException()

        override fun write(campus: MapCampus, resource: MapResource, bytes: ByteArray) {
            files[campus.mapId to resource] = bytes
        }
    }

    private var downloads = 0
    private var offline = false
    private val source = object : CampusMapSource {
        override suspend fun download(campus: MapCampus, resource: MapResource): ByteArray {
            downloads++
            if (offline) throw IOException()
            return byteArrayOf(campus.mapId.toByte(), resource.ordinal.toByte())
        }

        private fun decode(campus: MapCampus, layer: MapResource, bytes: ByteArray) {
            if (!bytes.contentEquals(byteArrayOf(campus.mapId.toByte(), layer.ordinal.toByte()))) throw IOException()
        }

        override fun decodeMap(campus: MapCampus, bytes: ByteArray): CampusMap {
            decode(campus, MapResource.Base, bytes)
            return CampusMap(CampusBounds(0f, 0f, 100f, 100f), emptyList(), emptyList(), emptyList())
        }

        override fun decodePlaces(campus: MapCampus, bytes: ByteArray): List<CampusPlace> {
            decode(campus, MapResource.Places, bytes)
            return listOf(CampusPlace("图书馆", MapPoint(50f, 50f), CampusPlaceKind.Books))
        }
    }

    @Test fun bothCampusesReopenOfflineWithoutAnActiveMemoryCache() = runBlocking {
        val first = MapQueries(source, cache)
        for (id in 1..2) {
            assertTrue(first.load(Campus(id)).savedOffline)
            assertTrue(first.loadPlaces(Campus(id))!!.savedOffline)
        }
        assertEquals(4, files.size)
        offline = true
        val reopened = MapQueries(source, cache)
        for (id in 2 downTo 1) {
            assertTrue(reopened.load(Campus(id)).savedOffline)
            assertEquals("图书馆", reopened.loadPlaces(Campus(id))!!.places.single().title)
        }
        assertEquals(4, downloads)
    }

    @Test fun damagedOptionalLayerIsRetriedWithoutLosingBaseMap() = runBlocking {
        val campus = Campus(1)
        MapQueries(source, cache).load(campus)
        files[1 to MapResource.Places] = byteArrayOf()
        offline = true
        val reopened = MapQueries(source, cache)
        assertNull(reopened.loadPlaces(campus))
        assertTrue(reopened.load(campus).savedOffline)
        offline = false
        assertTrue(reopened.loadPlaces(campus)!!.savedOffline)
        assertEquals(3, downloads)
        assertNotNull(MapQueries(source, cache).loadPlaces(campus))
        assertEquals(3, downloads)
    }
}
