package com.sh1roko.sdjupocket.dev

import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ServiceStoreTest {
    @get:Rule val dir = TemporaryFolder()
    private val store get() = ServiceStore(dir.root)
    private val provider = "a".repeat(64)
    private val owner = "b".repeat(64)
    private val other = "c".repeat(64)
    private val capability = "example.tasks@1"

    @Test fun bundledUpgradeMovesOnlyRulesAndKeepsProfilesSeparateOnRetry() {
        val profile = "campus-" + "c".repeat(64)
        check(File(dir.root, profile).mkdir())
        val store = ServiceStore(dir.root, object : com.sh1roko.sdjupocket.dev.sdju.ProtectedRecords {
            override fun protect(snapshot: ByteArray) = snapshot.reversedArray()
            override fun restore(envelope: ByteArray) = envelope.reversedArray()
        })
        store.begin().apply {
            set(storageAddress(owner, profile), "rules0", "campus")
            set(owner, "rules0", "guest")
            set(storageAddress(owner, "a"), "rules0", "first")
            set(storageAddress(owner, "a"), "rules1", "second")
            set(storageAddress(owner, "b"), "cache0", "course")
            commit()
        }
        repeat(2) { store.transferRules(owner, provider) }
        store.begin().apply {
            assertEquals("guest", get(provider, "rules0"))
            assertEquals("campus", get(storageAddress(provider, profile), "rules0"))
            assertNull(get(storageAddress(owner, profile), "rules0"))
            assertEquals("first", get(storageAddress(provider, "a"), "rules0"))
            assertEquals("second", get(storageAddress(provider, "a"), "rules1"))
            assertNull(get(storageAddress(provider, "b"), "rules0"))
            assertNull(get(storageAddress(provider, "b"), "cache0"))
        }
    }

    @Test fun sharesOnlyExplicitEventsAndCommitsAllParticipantsTogether() {
        val tx = store.begin()
        tx.set(owner, "count", "1")
        tx.set(provider, "count", "2")
        tx.emit(provider, owner, capability, "news", "新任务🎓")
        assertEquals("1", tx.get(owner, "count"))
        assertNull(store.begin().get(owner, "count"))
        assertNull(store.begin().poll(provider, owner, capability, "news"))
        tx.commit()
        assertThrows(IllegalStateException::class.java) { tx.commit() }
        assertThrows(IllegalStateException::class.java) { tx.set(owner, "count", "stale") }
        val restarted = store.begin()
        assertEquals("1", restarted.get(owner, "count"))
        assertEquals("2", restarted.get(provider, "count"))
        assertNull(restarted.get(other, "count"))
        assertEquals("新任务🎓", restarted.poll(provider, owner, capability, "news"))
        restarted.remove(owner, "count")
        restarted.commit()
        assertNull(store.begin().get(owner, "count"))
        assertEquals("2", store.begin().get(provider, "count"))
        assertNull(store.begin().poll(provider, owner, capability, "news"))
    }

    @Test fun queuesAreDirectionalAndNamespacedAndPollingRollsBackOnFailure() {
        store.begin().apply {
            emit(provider, owner, capability, "news", "first")
            emit(provider, owner, capability, "other", "different")
            emit(provider, owner, capability, "news", "second")
            commit()
        }
        store.begin().apply {
            assertEquals("first", poll(provider, owner, capability, "news"))
            set(owner, "count", "lost")
            // Invocation cancelled before commit.
        }
        store.begin().apply {
            assertNull(get(owner, "count"))
            assertNull(poll(owner, provider, capability, "news"))
            assertNull(poll(other, owner, capability, "news"))
            assertNull(poll(provider, other, capability, "news"))
            assertNull(poll(provider, owner, "example.tasks@2", "news"))
            assertEquals("first", poll(provider, owner, capability, "news"))
            assertEquals("second", poll(provider, owner, capability, "news"))
            assertNull(poll(provider, owner, capability, "news"))
            assertEquals("different", poll(provider, owner, capability, "other"))
            commit()
        }
    }

    @Test fun clearAndRevokeStopEvenTheFirstPendingWrite() {
        val inFlight = store.begin()
        inFlight.emit(provider, owner, capability, "news", "pending")
        store.pruneUnbound(owner, emptyMap(), invalidate = true)
        assertThrows(IllegalStateException::class.java) { inFlight.commit() }
        val stale = store.begin()
        stale.set(owner, "count", "revoked")
        store.clear(owner)
        assertThrows(IllegalStateException::class.java) { stale.commit() }
        assertNull(store.begin().get(owner, "count"))
        assertNull(store.begin().poll(provider, owner, capability, "news"))
    }

    @Test fun cancellationBeforePublishAlsoRollsBackConsumedEvents() {
        store.begin().apply {
            emit(provider, owner, capability, "news", "waiting")
            commit()
        }
        val tx = store.begin()
        assertEquals("waiting", tx.poll(provider, owner, capability, "news"))
        tx.set(owner, "name", "temporary")
        val pending = File(dir.root, "services-v1.pending")
        assertThrows(IllegalStateException::class.java) { tx.commit { !pending.exists() } }
        assertFalse(pending.exists())
        assertNull(store.begin().get(owner, "name"))
        assertEquals("waiting", store.begin().poll(provider, owner, capability, "news"))
    }

    @Test fun revokingOneBindingPreservesUnrelatedDataAndUninstallPurgesBothDirections() {
        store.begin().apply {
            set(provider, "count", "1")
            set(owner, "count", "2")
            emit(provider, owner, capability, "event", "gone")
            emit(other, owner, capability, "event", "also gone")
            emit(provider, owner, "other.api@1", "event", "kept")
            emit(owner, provider, capability, "event", "reverse")
            emit(provider, other, capability, "event", "unrelated")
            commit()
        }
        store.pruneUnbound(owner, mapOf("other.api@1" to SourceRef("another.plugin", provider)), invalidate = true)
        store.begin().apply {
            assertNull(poll(provider, owner, capability, "event"))
            assertNull(poll(other, owner, capability, "event"))
            assertEquals("kept", poll(provider, owner, "other.api@1", "event"))
            assertEquals("reverse", poll(owner, provider, capability, "event"))
            assertEquals("2", get(owner, "count"))
        }
        store.clear(owner)
        store.begin().apply {
            assertNull(get(owner, "count"))
            assertEquals("1", get(provider, "count"))
            assertNull(poll(provider, owner, "other.api@1", "event"))
            assertNull(poll(owner, provider, capability, "event"))
            assertEquals("unrelated", poll(provider, other, capability, "event"))
        }
        store.pruneUnbound(other, emptyMap())
        assertNull(store.begin().poll(provider, other, capability, "event"))
    }

    @Test fun writesConflictAcrossStoreInstancesAndFailedReplacementPreservesPreviousSnapshot() {
        val first = store.begin()
        val delayed = store.begin()
        first.set(provider, "key", "first")
        first.commit()
        delayed.set(provider, "key", "delayed")
        assertThrows(IllegalStateException::class.java) { delayed.commit() }
        assertTrue(File(dir.root, "services-v1.pending").mkdir())
        val blocked = store.begin()
        blocked.set(provider, "key", "blocked")
        assertThrows(IOException::class.java) { blocked.commit() }
        assertEquals("first", store.begin().get(provider, "key"))
    }

    @Test fun invalidOrDamagedSnapshotIsNotSilentlyResetOrOverwritten() {
        store.begin().apply { set(owner, "name", "demo"); commit() }
        val pending = store.begin().apply { set(owner, "name", "pending") }
        val file = File(dir.root, "services-v1.bin")
        val bytes = file.readBytes()
        val flipped = bytes.clone().apply { this[lastIndex - 4] = 'x'.code.toByte() }
        for (bad in listOf(flipped, bytes.copyOf(5), bytes + 0.toByte(), byteArrayOf())) {
            file.writeBytes(bad)
            assertThrows(IllegalStateException::class.java) { store.begin() }
            assertThrows(IllegalStateException::class.java) { store.clear(owner) }
            assertArrayEquals(bad, file.readBytes())
        }
        assertThrows(IllegalStateException::class.java) { pending.commit() }
        assertEquals(0L, file.length())
    }

    @Test fun manualRecoveryOnlyReplacesCorruptSnapshotsAndRejectsOldTransactions() {
        store.begin().apply { set(provider, "key", "old"); commit() }
        assertFalse(store.isDamaged())
        assertThrows(IllegalStateException::class.java) { store.resetDamaged() }
        val pending = store.begin()
        assertEquals("old", pending.get(provider, "key"))
        pending.set(provider, "key", "resurrected")
        File(dir.root, "services-v1.bin").writeText("corrupt")
        assertThrows(ServiceStore.Damaged::class.java) { store.begin() }
        assertTrue(store.isDamaged())
        store.resetDamaged()
        assertFalse(store.isDamaged())
        assertThrows(IllegalStateException::class.java) { pending.commit() }
        assertNull(store.begin().get(provider, "key"))
        store.begin().apply { set(provider, "key", "new"); commit() }
        assertEquals("new", store.begin().get(provider, "key"))
    }

    @Test fun validatesAddressesExactUtf8BoundariesAndPerPluginQuotasBeforeMutation() {
        val tx = store.begin()
        val exact = "🎓".repeat(512)
        for (bad in listOf("", ".", "Upper", "../escape", "a".repeat(33))) {
            assertThrows(IllegalArgumentException::class.java) { tx.set(owner, bad, "x") }
            assertThrows(IllegalArgumentException::class.java) { tx.poll(provider, owner, capability, bad) }
        }
        for (bad in listOf("x", "demo.api@0", "demo.api@0001", "demo.api@10000", "a".repeat(79) + ".b@1")) {
            assertThrows(IllegalArgumentException::class.java) { tx.emit(provider, owner, bad, "t", "") }
        }
        assertThrows(IllegalArgumentException::class.java) { tx.set("../owner", "key", "x") }
        assertThrows(IllegalArgumentException::class.java) { tx.emit(owner, owner, capability, "t", "") }
        assertThrows(IllegalArgumentException::class.java) { tx.set(owner, "key", "\uD800") }
        assertThrows(IllegalArgumentException::class.java) { tx.set(owner, "key", exact + "a") }
        assertThrows(IllegalArgumentException::class.java) { tx.emit(provider, owner, capability, "t", exact + "a") }
        repeat(16) { tx.set(owner, "k$it", "ok") }
        assertThrows(IllegalArgumentException::class.java) { tx.set(owner, "excess", "x") }
        tx.set(owner, "k0", exact)
        tx.set(other, "excess", "")
        repeat(8) { tx.emit(provider, owner, capability, "t", exact) }
        assertThrows(IllegalArgumentException::class.java) { tx.emit(provider, owner, capability, "t", "excess") }
        repeat(8) { tx.emit(provider, owner, capability, "next", "ok") }
        assertThrows(IllegalArgumentException::class.java) { tx.emit(other, owner, capability, "last", "excess") }
        assertThrows(IllegalArgumentException::class.java) { tx.emit(provider, other, capability, "last", "excess") }
        tx.commit()
        assertEquals(exact, store.begin().poll(provider, owner, capability, "t"))
        assertEquals(exact, store.begin().get(owner, "k0"))
        assertEquals("", store.begin().get(other, "excess"))
    }
}
