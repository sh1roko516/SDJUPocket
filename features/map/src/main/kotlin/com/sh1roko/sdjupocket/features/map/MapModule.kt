package com.sh1roko.sdjupocket.features.map

import com.sh1roko.sdjupocket.contracts.map.*
import com.sh1roko.sdjupocket.data.map.CampusMap
import com.sh1roko.sdjupocket.data.map.CampusMapResult
import com.sh1roko.sdjupocket.data.map.CampusPlace
import com.sh1roko.sdjupocket.data.map.CampusPlaceLayer
import com.sh1roko.sdjupocket.platform.api.*
import java.io.IOException
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

object MapCapabilities {
    const val MODULE_ID = "official.map"
    private val version = Version(1, 0, 0)
    val reader = Offer(Key("campus.map.read", CampusMapService::class), version)
    val source = Offer(Key("campus.map.source", CampusMapSource::class), version)
    val cache = Offer(Key("campus.map.cache", CampusMapCache::class), version)
    private val supported = VersionRange(version, Version(2, 0, 0))
    val sourceNeed = Need(source.key, supported)
    val cacheNeed = Need(cache.key, supported)
}

class MapModule : PocketModule {
    override val descriptor = with(MapCapabilities) {
        Descriptor(
            id = MODULE_ID,
            version = reader.version,
            scope = Scope.ACCOUNT,
            provides = listOf(reader),
            requires = listOf(sourceNeed, cacheNeed),
        )
    }

    override fun create(inputs: Inputs): ModuleSession {
        val service = MapQueries(inputs.required(MapCapabilities.sourceNeed), inputs.required(MapCapabilities.cacheNeed))
        return object : ModuleSession {
            override suspend fun start(outputs: Outputs) = outputs.bind(MapCapabilities.reader, service)
            override suspend fun stop() = Unit
        }
    }
}

internal class MapQueries(
    private val source: CampusMapSource,
    private val cache: CampusMapCache,
) : CampusMapService {
    // Concurrent windows share decoded layers while they are displayed. Closing the last
    // map must not leave the entire mesh pinned in memory for the rest of the login.
    private class Layer<T : Any> {
        val mutex = Mutex()
        var saved: WeakReference<T>? = null
    }
    private val bases = ConcurrentHashMap<MapCampus, Layer<CampusMap>>()
    private val places = ConcurrentHashMap<MapCampus, Layer<List<CampusPlace>>>()

    override suspend fun load(campus: MapCampus) = read(
        campus, MapResource.Base, bases.getOrPut(campus) { Layer() }, source::decodeMap, ::CampusMapResult,
    )

    override suspend fun loadPlaces(campus: MapCampus): CampusPlaceLayer? = try {
        read(campus, MapResource.Places, places.getOrPut(campus) { Layer() }, source::decodePlaces, ::CampusPlaceLayer)
    } catch (_: IOException) {
        currentCoroutineContext().ensureActive()
        null
    }

    private suspend fun <T : Any, R> read(
        campus: MapCampus, resource: MapResource, layer: Layer<T>,
        decode: (MapCampus, ByteArray) -> T, result: (T, Boolean) -> R,
    ): R = withContext(Dispatchers.IO) {
        layer.mutex.withLock {
            layer.saved?.get()?.let { return@withLock result(it, true) }
            val cached = try {
                decode(campus, cache.read(campus, resource))
            } catch (_: IOException) {
                null
            }
            currentCoroutineContext().ensureActive()
            if (cached != null) {
                layer.saved = WeakReference(cached)
                return@withLock result(cached, true)
            }

            val bytes = source.download(campus, resource)
            currentCoroutineContext().ensureActive()
            val data = decode(campus, bytes)
            currentCoroutineContext().ensureActive()
            val saved = try {
                cache.write(campus, resource, bytes)
                layer.saved = WeakReference(data)
                true
            } catch (_: IOException) {
                // The visible map remains usable. A later explicit sync can retry persistence.
                false
            }
            result(data, saved)
        }
    }
}
