package com.sh1roko.sdjupocket.dev

import java.io.File
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LearningAccessTest {
    @get:Rule val dir = TemporaryFolder()
    private val entered = CompletableDeferred<Unit>()
    private val response = CompletableDeferred<Unit>()
    private var writes = 0
    private var key: String? = "first"
    private val connection = object : LearningConnection {
        override fun current() = key?.let { LearningFeed(it, true, 1L, false) { _, _, _, _, _ -> "[]" } }
        override fun clear() { key = null }
        override suspend fun prepare(submission: LearningSubmission?): () -> Unit {
            entered.complete(Unit)
            withContext(NonCancellable) { response.await() }
            return { writes++ }
        }
    }
    private val shelf by lazy { ExtensionShelf(dir.root, learning = connection) }
    private val sample by lazy {
        File(System.getProperty("shell.examples"), "examples/adapter.chaoxing.sdplugin").inputStream().use(Preview::read)
    }
    private val entry get() = sample.entry
    private fun allow() = shelf.allowLearning(entry, true, shelf.load().revision)

    @Test fun signOutOrDisableInvalidatesInFlightReadsAndPreventsRegrant() = runBlocking {
        val initial = shelf.install(sample)
        assertThrows(LearningDenied::class.java) { shelf.snapshot(entry) }
        val inventory = allow()
        assertTrue(inventory.canReadLearning(entry))
        val reopened = ExtensionShelf(dir.root, learning = connection)
        assertTrue(reopened.load().canReadLearning(entry))
        val before = shelf.snapshot(entry)
        val pending = launch { shelf.syncLearning(inventory.revision, null) }
        withTimeout(3000) { entered.await() }
        val off = shelf.toggle(entry).byId.getValue(entry.spec.id)
        response.complete(Unit)
        pending.join()
        assertTrue(pending.isCancelled)
        assertEquals(0, writes)
        assertFalse(shelf.isCurrent(before))
        assertFalse(shelf.toggle(off).canReadLearning(entry))
        assertThrows(IllegalArgumentException::class.java) { shelf.allowLearning(entry, true, initial.revision) }
        val approved = allow()
        shelf.signOutLearning(approved.revision)
        assertNull(shelf.snapshot(entry).learning)
        key = "second"
        assertFalse(shelf.load().canReadLearning(entry))
        allow()
        shelf.remove(entry.fileName, entry)
        assertFalse(shelf.install(sample).canReadLearning(entry))
    }

    @Test fun syncReplacesFrameOnlyOnSuccessAndKeepsThePageOpen() = runBlocking {
        shelf.install(sample)
        val before = allow()
        response.complete(Unit)
        val updated = shelf.syncLearning(before.revision, null)
        assertEquals(1, writes)
        assertTrue(updated.revision > before.revision)
        val display = OpenPage(error = "old")
        val page = ShellState(inventory = before, selected = entry, display = display)
        assertSame(display, page.afterLearningSync(null, "offline").display)
        val refreshed = page.afterLearningSync(updated, null)
        assertEquals(entry, refreshed.selected)
        assertSame(updated, refreshed.inventory)
        assertNotSame(display, refreshed.display)
        assertNotNull(refreshed.display)
    }
}
