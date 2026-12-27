package com.sh1roko.sdjupocket.modules

import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ModuleStoreTest {
    @Test fun corruptOrPartialPreferencesCannotDisableRecoveryOrStartInactiveModules() {
        val raw = ModuleStore.encode(setOf(Builtin.Notice.id, Builtin.ScheduleData.id))
        val restored = ModuleStore.decode(raw)
        assertFalse(restored.enabled(Builtin.Notice))
        assertFalse(restored.enabled(Builtin.ScheduleView))
        assertTrue(restored.enabled(Builtin.Host))
        listOf("", "v2\nend", raw.dropLast(1), "v1\n../file\nend", "v1\n${Builtin.Host.id}\nend").forEach {
            assertThrows(IllegalArgumentException::class.java) { ModuleStore.decode(it) }
        }
    }

    @Test fun storageFailureDoesNotPublishOrReleaseAnything() = runBlocking {
        val old = ModuleSnapshot()
        val store = ModuleStore(old, { throw IOException("full") })
        var cleaned = false
        store.watch(Builtin.Notice) { cleaned = true }
        assertFalse(store.setEnabled(Builtin.Notice, false, old))
        assertFalse(cleaned)
        assertSame(old, store.state.value)
        assertSame(old, store.current)
        assertFalse(store.setEnabled(Builtin.Host, false, old))
    }

    @Test fun revokeAndRestoreDoNotReactivateOldCallbacksOrAcceptOutdatedConfirmations() = runBlocking {
        val initial = ModuleSnapshot()
        var disk = ""
        val store = ModuleStore(initial, { disk = ModuleStore.encode(it) })
        val events = mutableListOf<String>()
        store.watch(Builtin.ScheduleView) { error("cleanup failed") }
        store.watch(Builtin.ScheduleView) {
            assertFalse(store.current.enabled(Builtin.ScheduleData))
            assertFalse(ModuleStore.decode(disk).enabled(Builtin.ScheduleView))
            events += "view"
        }
        store.watch(Builtin.Notice) { events += "notice" }
        store.watch(Builtin.ScheduleView) { events += "removed" }.close()
        assertTrue(store.setEnabled(Builtin.ScheduleData, false, initial))
        store.watch(Builtin.ScheduleData) { events += "blocked" }
        assertTrue(store.setEnabled(Builtin.ScheduleData, true, store.current))
        assertFalse(store.setEnabled(Builtin.Notice, false, initial))
        assertTrue(store.setEnabled(Builtin.ScheduleData, false, store.current))
        assertEquals(listOf("view", "blocked"), events)
    }

    @Test fun callbackCannotPublishIntoNewActivation() = runBlocking {
        val store = ModuleStore(ModuleSnapshot(), {})
        val first = checkNotNull(store.admission(Builtin.Electricity))
        store.setEnabled(Builtin.Clock, false, store.current)
        assertTrue(first.commit { true })
        store.setEnabled(Builtin.Electricity, false, store.current)
        assertNull(store.admission(Builtin.Electricity))
        store.setEnabled(Builtin.Electricity, true, store.current)
        check(runCatching { first.commit { true } }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertTrue(store.admission(Builtin.Electricity)!!.commit { true })
    }

    @Test fun unknownEntriesLeaveSpaceForAllLocalToggles() {
        val ids = (1..126).map { "future.$it" }.toSet()
        val known = Builtin.entries.filter { it != Builtin.Host }.map { it.id }
        val state = ModuleStore.decode(ModuleStore.encode(ids + known))
        assertEquals(ids + known, state.disabled)
    }

    @Test fun oneOfTwoConcurrentPreviewsCanPublish() = runBlocking {
        val writes = AtomicInteger()
        val initial = ModuleSnapshot()
        val store = ModuleStore(initial, { writes.incrementAndGet() })
        val results = listOf(Builtin.Notice, Builtin.Clock).map {
            async { store.setEnabled(it, false, initial) }
        }.awaitAll()
        assertEquals(1, results.count { it })
        assertEquals(1, writes.get())
        assertSame(store.current, store.state.value)
    }
}
