package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.contracts.electricity.*
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.features.electricity.ElectricityCapabilities
import com.sh1roko.sdjupocket.features.electricity.ElectricityModule
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ElectricityProvidersTest {
    private val calls = mutableListOf<String>()

    private suspend fun load(
        meter: (() -> ElectricityUpdate)? = null,
        fallback: ElectricityUpdate = ElectricityUpdate.Saved,
        cached: Boolean = true,
        authorized: Boolean = false,
        force: Boolean = false,
        offline: Boolean = false,
    ): ElectricityReport {
        val roomId = "test-room"
        fun row(today: LocalDate) = ElecReading(roomId, today.toString(), 1.0, 0.0)
        val local = object : ElectricityLocal {
            override fun latest(room: String, today: LocalDate): ElecReading? {
                calls += "cache"
                return if (cached) row(today) else null
            }
            override fun recent(room: String, today: LocalDate) = error("Unexpected widget read")
        }
        val query = object : ElectricityQuery {
            override val revision = 1L
            override val preferLive = authorized
            override val meterAvailable = meter != null
            override suspend fun updateMeter(): ElectricityUpdate {
                calls += "meter"
                return checkNotNull(meter).invoke()
            }
            override suspend fun updateFallback(cached: Boolean): ElectricityUpdate {
                calls += "fallback:$cached"
                return fallback
            }
            override suspend fun readings(today: LocalDate): List<ElecReading> {
                calls += "rows"
                return listOf(row(today))
            }
        }
        val source = ElectricitySource { _, localOnly ->
            assertEquals(offline, localOnly)
            query
        }
        val keys = ElectricityCapabilities
        val runtime = assembleModules(listOf(
            ElectricityModule(),
            provider(keys.local) { local },
            provider(keys.source) { source },
        ))
        try {
            val reader = runtime.app.child().service(keys.MODULE_ID, keys.reader)
            return checkNotNull(reader.load(roomId, forceRefresh = force, localOnly = offline))
        } finally {
            runtime.app.close()
        }
    }

    @Test fun meterSuccessSkipsBothCacheProbeAndFallback() = runBlocking {
        assertEquals(ElectricityOrigin.METER, load(meter = { ElectricityUpdate.Saved }).origin)
        assertEquals(listOf("meter", "rows"), calls)
    }

    @Test fun meterFailureTriesFallbackEvenWithCacheAndKeepsEachError() = runBlocking {
        val report = load(meter = { ElectricityUpdate.Failed("meter") }, fallback = ElectricityUpdate.Failed("epay"))
        assertEquals(listOf("meter", "cache", "fallback:true", "rows"), calls)
        assertEquals(ElectricityOrigin.LOCAL, report.origin)
        assertEquals("meter", report.meterError)
        assertEquals("epay", report.fallbackError)
    }

    @Test fun zeroCountsAsCachedAndRefreshPolicyControlsFallback() = runBlocking {
        assertEquals(ElectricityOrigin.LOCAL, load().origin)
        assertEquals(listOf("cache", "rows"), calls)
        calls.clear()
        assertEquals(ElectricityOrigin.FALLBACK, load(force = true).origin)
        assertEquals(listOf("cache", "fallback:true", "rows"), calls)
        calls.clear()
        assertEquals(ElectricityOrigin.FALLBACK, load(authorized = true).origin)
        assertEquals(listOf("cache", "fallback:true", "rows"), calls)
        calls.clear()
        assertEquals(ElectricityOrigin.FALLBACK, load(cached = false).origin)
        assertEquals(listOf("cache", "fallback:false", "rows"), calls)
    }

    @Test fun offlineSkipsProvidersEvenWhenForced() = runBlocking {
        assertEquals(ElectricityOrigin.LOCAL, load(meter = { error("Offline") }, force = true, offline = true).origin)
        assertEquals(listOf("rows"), calls)
    }

    @Test fun cancellationNeverFallsThrough() = runBlocking {
        val cancelled = CancellationException("Account closed")
        assertSame(cancelled, runCatching { load(meter = { throw cancelled }) }.exceptionOrNull())
        assertEquals(listOf("meter"), calls)
    }
}
