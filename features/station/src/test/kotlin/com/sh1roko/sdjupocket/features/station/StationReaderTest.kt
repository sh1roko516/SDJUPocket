package com.sh1roko.sdjupocket.features.station

import com.sh1roko.sdjupocket.contracts.station.StationClock
import com.sh1roko.sdjupocket.contracts.station.StationService
import com.sh1roko.sdjupocket.contracts.station.StationSummary.*
import com.sh1roko.sdjupocket.platform.api.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class StationReaderTest {
    private var now = 123L
    private val reader = StationReader { now }
    private val ready = Ready(3, false)

    @Test fun windowsShareTheResultAndOnlyTheLatestQueryMayFinishOnce() {
        val first = reader.begin()
        val loading = reader.state.value
        assertTrue(loading.loading && first.current)
        val latest = reader.begin()
        assertNotSame(loading, reader.state.value)
        assertTrue(reader.state.value.loading && latest.current)
        assertFalse(first.current)
        first.abandon()
        assertFalse(first.complete(ready))
        assertNull(reader.state.value.summary)
        assertTrue(latest.complete(ready))
        assertFalse(latest.current)
        assertFalse(latest.complete(Unavailable))
        val saved = reader.state.value
        assertFalse(saved.loading)
        assertNull(reader.tryBegin(saved))
        assertEquals(ready, saved.summary)
        assertEquals(now + 180_000L, saved.expiresAt)
        val pending = reader.begin()
        assertTrue(reader.state.value.loading)
        assertEquals(saved.summary, reader.state.value.summary)
        assertEquals(saved.expiresAt, reader.state.value.expiresAt)
        reader.invalidate()
        assertFalse(pending.current)
        assertFalse(pending.complete(LoginRequired))
        val empty = reader.state.value
        assertNull(empty.summary)
        assertFalse(empty.loading)
        reader.invalidate()
        assertNotSame(empty, reader.state.value)
        assertNull(reader.tryBegin(empty))
        val stale = reader.begin()
        reader.invalidate()
        assertFalse(stale.complete(ready))
    }

    @Test fun concurrentVisibleCardsClaimOnceAndCanRecoverAfterDisposal() = runBlocking {
        val idle = reader.state.value
        val claim = (1..12).map {
            async(Dispatchers.Default) { reader.tryBegin(idle) }
        }.awaitAll().filterNotNull().single()
        assertTrue(claim.current && reader.state.value.loading)
        assertNull(reader.tryBegin(reader.state.value))
        claim.abandon()
        assertFalse(reader.state.value.loading || claim.current)
        assertFalse(claim.complete(ready))
        assertNull(reader.tryBegin(idle))
        val replacement = checkNotNull(reader.tryBegin(reader.state.value))
        claim.abandon()
        assertTrue(replacement.current)
        val page = reader.begin()
        assertFalse(replacement.current)
        replacement.abandon()
        assertTrue(page.complete(ready))
        reader.begin().abandon()
        assertFalse(reader.state.value.loading)
        assertEquals(ready, reader.state.value.summary)
    }

    @Test fun expiryPreservesAnInFlightRefreshAndStaleTimersCannotClearANewerResult() {
        val zero = Ready(0, false)
        assertTrue(reader.begin().complete(zero))
        val first = reader.state.value
        assertTrue(reader.begin().complete(zero))
        val sameValues = reader.state.value
        assertNotSame(first, sameValues)
        val inFlight = reader.begin()
        val refreshing = reader.state.value
        now = first.expiresAt - 1
        reader.evictExpired(refreshing)
        assertSame(refreshing, reader.state.value)
        now++
        reader.evictExpired(first)
        reader.evictExpired(sameValues)
        assertSame(refreshing, reader.state.value)
        reader.evictExpired(refreshing)
        assertNull(reader.state.value.summary)
        assertTrue(reader.state.value.loading && inFlight.current)
        assertNull(reader.tryBegin(reader.state.value))
        assertTrue(inFlight.complete(ready))
        assertEquals(ready, reader.state.value.summary)
    }

    @Test fun failuresExpireSoonerAndNeverMasqueradeAsZero() {
        for (status in listOf(LoginRequired, Unavailable)) {
            assertTrue(reader.begin().complete(status))
            val value = reader.state.value
            assertSame(status, value.summary)
            assertEquals(now + 30_000L, value.expiresAt)
            now = value.expiresAt
            reader.evictExpired(value)
            assertNull(reader.state.value.summary)
        }
        now = Long.MAX_VALUE - 1L
        assertTrue(reader.begin().complete(ready))
        assertEquals(Long.MAX_VALUE, reader.state.value.expiresAt)
    }

    @Test fun concurrentCallbacksCannotConsumeOneTicketTwice() = runBlocking {
        val ticket = reader.begin()
        val accepted = (1..12).map { n ->
            async(Dispatchers.Default) { ticket.complete(Ready(n, false)) }
        }.awaitAll()
        assertEquals(1, accepted.count { it })
        assertEquals(Ready(accepted.indexOf(true) + 1, false), reader.state.value.summary)
    }

    @Test fun aLateCompletionCannotReviveAClosedSessionEvenWhenAlreadyPublishing() {
        lateinit var service: StationReader
        service = StationReader {
            service.close()
            now
        }
        assertFalse(service.begin().complete(ready))
        assertNull(service.state.value.summary)
        assertFalse(service.begin().complete(ready))
    }

    @Test fun platformCreatesOneReaderPerAccountAndStopsItPermanently() = runBlocking {
        val registration = StationRegistration.reader
        val descriptor = registration.module.descriptor
        assertEquals("official.station", descriptor.id)
        assertEquals("campus.station.read", registration.offer.key.id)
        assertEquals(Version(1, 0, 0), registration.offer.version)
        assertEquals("campus.station.clock", StationCapabilities.clockNeed.key.id)
        assertEquals("official.station.view", StationRegistration.View.id)
        assertEquals("summary", StationRegistration.summary)
        assertEquals("parcels", StationRegistration.View.page)
        assertEquals("open", StationRegistration.View.action)
        assertEquals(40, StationRegistration.View.position)
        assertEquals(Scope.ACCOUNT, descriptor.scope)
        assertSame(StationCapabilities.reader, registration.offer)
        assertEquals(listOf(registration.offer), descriptor.provides)
        assertEquals(listOf(StationCapabilities.clockNeed), descriptor.requires)
        val inputs = object : Inputs {
            @Suppress("UNCHECKED_CAST")
            override fun <T : Any> required(need: Need<T>): T {
                assertSame(StationCapabilities.clockNeed, need)
                return StationClock { now } as T
            }
            override fun <T : Any> optional(need: Need<T>): T? = error("unexpected optional need")
        }
        val services = mutableListOf<StationService>()
        val outputs = object : Outputs {
            override fun <T : Any> bind(offer: Offer<T>, value: T) {
                assertSame(registration.offer, offer)
                services.add(value as StationService)
            }
        }
        val first = registration.module.create(inputs)
        val second = registration.module.create(inputs)
        first.start(outputs)
        second.start(outputs)
        val (a, b) = services
        assertTrue(a.begin().complete(ready))
        assertNull(b.state.value.summary)
        val pending = a.begin()
        first.stop()
        first.stop()
        assertNull(a.state.value.summary)
        assertFalse(a.state.value.loading || pending.current)
        assertNull(a.tryBegin(a.state.value))
        assertFalse(pending.complete(ready))
        assertFalse(a.begin().complete(ready))
        assertTrue(b.begin().complete(ready))
        second.stop()
    }
}
