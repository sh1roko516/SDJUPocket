package com.sh1roko.sdjupocket.data.local

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomPreferencesTest {
    private class Store(legacy: String? = "100001") {
        val values = ConcurrentHashMap<String, String>().apply {
            if (legacy != null) put("room_no", legacy)
        }
        var progress = emptySet<String>()
        var readings = emptySet<String>()
        var migrations = 0

        fun instance(beforeReadings: () -> Unit = {}) = RoomPreferences(
            read = values::get,
            progressOwners = { room ->
                assertEquals("100001", room)
                progress
            },
            readingOwners = { room ->
                assertEquals("100001", room)
                beforeReadings()
                readings
            },
            persist = { key, value, retireLegacy ->
                if (key != null) values[key] = value
                if (retireLegacy) {
                    migrations++
                    values.remove("room_no")
                }
            },
        )
    }

    @Test fun switchingAndSigningOutNeverExposeAnotherAccountsRoom() {
        val rooms = Store(null).instance { error("No legacy value to resolve") }
        rooms.migrate()
        rooms.saveFor("first", "100001")
        assertEquals("", rooms.readFor(""))
        assertEquals("", rooms.readFor("second"))
        rooms.saveFor("second", "100002")
        assertEquals("100001", rooms.readFor("first"))
        assertEquals("100002", rooms.readFor("second"))
    }

    @Test fun migratedRoomSurvivesLaterUseByAnotherAccountAndProcessRestart() {
        for ((progress, readings) in listOf(
            setOf("first") to emptySet<String>(),
            emptySet<String>() to setOf("first"),
            setOf("first") to setOf("first"),
        )) {
            val store = Store()
            store.progress = progress
            store.readings = readings
            val rooms = store.instance()
            assertEquals("", rooms.readFor("first"))
            rooms.migrate()
            assertFalse("room_no" in store.values.keys)
            assertEquals("100001", rooms.readFor("first"))
            assertEquals("", rooms.readFor("second"))
            rooms.saveFor("second", "100001")
            store.progress += "second"
            val reopened = store.instance { error("Legacy history must not be consulted again") }
            reopened.migrate()
            assertEquals("100001", reopened.readFor("first"))
            assertEquals("100001", reopened.readFor("second"))
            assertEquals(1, store.migrations)
        }
    }

    @Test fun staleHistoryCannotReplaceAnExistingPreferenceEvenIfExplicitlyCleared() {
        for (value in listOf("", "100002")) {
            val store = Store()
            store.readings = setOf("first")
            store.instance().saveFor("first", value)
            store.instance().migrate()
            assertEquals(value, store.instance().readFor("first"))
        }
    }

    @Test fun failedHistoryReadLeavesMigrationPendingAndNoOwnerAssigned() {
        val store = Store()
        store.progress = setOf("first")
        val rooms = store.instance { error("Database unavailable") }
        assertThrows(IllegalStateException::class.java) { rooms.migrate() }
        assertEquals("", rooms.readFor("first"))
        assertEquals("100001", store.values["room_no"])
        store.instance().migrate()
        assertEquals("100001", rooms.readFor("first"))
    }

    @Test fun noEvidenceOrConflictingEvidenceIsNeverReinterpretedOnRestart() {
        for (store in listOf(
            Store(),
            Store("not-a-room"),
            Store().apply { progress = setOf("first", "second") },
            Store().apply { readings = setOf("first", "second") },
            Store().apply { progress = setOf("first"); readings = setOf("second") },
        )) {
            store.instance().migrate()
            store.progress = setOf("first")
            store.readings = emptySet()
            val reopened = store.instance()
            reopened.migrate()
            assertEquals("", reopened.readFor("first"))
            assertEquals("", reopened.readFor("second"))
            assertEquals(1, store.migrations)
        }
    }

    @Test fun pendingDatabaseReadDoesNotBlockAnotherInstanceOrReplaceANewerEdit() = runBlocking {
        val store = Store()
        store.readings = setOf("first")
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val old = store.instance {
            started.countDown()
            assertTrue(resume.await(5, TimeUnit.SECONDS))
        }
        val migration = async(Dispatchers.IO) { old.migrate() }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            val next = store.instance()
            next.saveFor("first", "100003")
            next.migrate()
        } finally {
            resume.countDown()
        }
        migration.await()
        assertEquals(1, store.migrations)
        assertEquals("100003", old.readFor("first"))
    }
}
