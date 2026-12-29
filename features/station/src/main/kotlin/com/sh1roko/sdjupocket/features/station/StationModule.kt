package com.sh1roko.sdjupocket.features.station

import com.sh1roko.sdjupocket.contracts.station.*
import com.sh1roko.sdjupocket.platform.api.*
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

object StationCapabilities {
    const val MODULE_ID = "official.station"
    private val version = Version(1, 0, 0)
    private val supported = VersionRange(version, Version(2, 0, 0))

    val reader = Offer(Key("campus.station.read", StationService::class), version)
    val clock = Offer(Key("campus.station.clock", StationClock::class), version)
    val clockNeed = Need(clock.key, supported)
}

class StationModule : PocketModule {
    override val descriptor = with(StationCapabilities) {
        Descriptor(
            id = MODULE_ID,
            version = reader.version,
            scope = Scope.ACCOUNT,
            provides = listOf(reader),
            requires = listOf(clockNeed),
        )
    }

    override fun create(inputs: Inputs): ModuleSession {
        val reader = StationReader(inputs.required(StationCapabilities.clockNeed))
        return object : ModuleSession {
            override suspend fun start(outputs: Outputs) = outputs.bind(StationCapabilities.reader, reader)
            override suspend fun stop() = reader.close()
        }
    }
}

/** One session per account. Timers belong to visible hosts, so an idle reader has no running job. */
internal class StationReader(private val clock: StationClock) : StationService {
    private class Entry(
        val revision: Long,
        summary: StationSummary? = null,
        expiresAt: Long = 0L,
        val ticket: StationUpdate? = null,
    ) {
        val snapshot = StationSnapshot(summary, expiresAt, loading = ticket != null, parcelRevision = revision)

        fun withTicket(next: StationUpdate?) = Entry(revision, snapshot.summary, snapshot.expiresAt, next)
    }

    private val closed = Entry(0)
    private val active = AtomicReference(Entry(0))
    private val snapshots = MutableStateFlow(active.get().snapshot)
    override val state = snapshots.asStateFlow()

    // Claim the ticket and its result atomically. Always publish the newest snapshot if a
    // second window races this notification. Observers can resume inline without a reader lock.
    private inline fun change(transform: (Entry) -> Entry?): Boolean {
        while (true) {
            val before = active.get()
            if (before === closed) return false
            val after = transform(before) ?: return false
            if (!active.compareAndSet(before, after)) continue
            snapshots.update { active.get().snapshot }
            return true
        }
    }

    override fun begin(): StationUpdate {
        val ticket = Ticket()
        change { it.withTicket(ticket) }
        return ticket
    }

    override fun tryBegin(expected: StationSnapshot): StationUpdate? {
        if (expected.summary != null || expected.loading) return null
        val ticket = Ticket()
        val claimed = change { if (it.snapshot === expected) it.withTicket(ticket) else null }
        return if (claimed) ticket else null
    }

    private inner class Ticket : StationUpdate {
        override val current get() = active.get().ticket === this

        override fun complete(summary: StationSummary): Boolean = change { entry ->
            if (entry.ticket !== this) return@change null
            val ttl = if (summary is StationSummary.Ready) 180_000L else 30_000L
            val expires = clock.nowMillis().coerceAtMost(Long.MAX_VALUE - ttl) + ttl
            Entry(entry.revision, summary, expires)
        }

        override fun abandon() {
            change { if (it.ticket === this) it.withTicket(null) else null }
        }
    }

    override fun invalidate(parcelsChanged: Boolean) {
        change { Entry(if (parcelsChanged) it.revision + 1 else it.revision) }
    }

    override fun evictExpired(expected: StationSnapshot) {
        if (expected.summary == null) return
        change { entry ->
            if (entry.snapshot !== expected || clock.nowMillis() < expected.expiresAt) null
            else Entry(entry.revision, ticket = entry.ticket)
        }
    }

    fun close() {
        active.set(closed)
        snapshots.value = closed.snapshot
    }
}
