package com.sh1roko.sdjupocket.features.academic

import com.sh1roko.sdjupocket.contracts.academic.*
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AcademicQueriesTest {
    private class Memory<T : Any>(var snapshot: AcademicSnapshot<T>? = null) : AcademicCache<T> {
        override var revision = 0L
        var beforeSave: () -> Unit = {}
        var afterSave: suspend () -> Unit = {}
        var reads = 0
        var beforeRead: suspend () -> Unit = {}
        var readFailure: Exception? = null
        var saveFailure: Exception? = null
        var writes = 0
        override suspend fun read(): AcademicSnapshot<T>? {
            reads++
            beforeRead()
            readFailure?.let { throw it }
            return snapshot
        }

        override suspend fun save(data: T, fetchedAt: Long, expectedRevision: Long, committed: () -> Unit) {
            beforeSave()
            if (revision != expectedRevision) return
            saveFailure?.let { throw it }
            writes++
            snapshot = AcademicSnapshot(data, fetchedAt)
            committed()
            afterSave()
        }
    }

    private val exams = Memory<List<ExamGroup>>()
    private val grades = Memory<List<GradeTerm>>()
    private val plan = Memory<TrainingPlan>()
    private val storage = AcademicStorage(exams, grades, plan)
    private var examRead: suspend () -> List<ExamGroup> = { emptyList() }
    private var onlineGrades: List<GradeTerm> = emptyList()
    private val source = object : AcademicSource {
        override suspend fun exams() = examRead()
        override suspend fun grades() = onlineGrades
        override suspend fun plan() = TrainingPlan("test", Credits("3", "1", "", "", emptyMap()), emptyList())
    }
    private val reader = AcademicQueries(storage, source) { 200L }

    @Test fun offlineEmptyAndAbsentAreDistinctAndDoNotWrite() = runBlocking {
        exams.snapshot = AcademicSnapshot(emptyList(), 10L)
        val offline = AcademicQueries(storage, null)
        assertNull(offline.plan.refresh())
        assertTrue(offline.exams.refresh()!!.data.isEmpty())
        assertEquals(AcademicOrigin.CACHE, offline.exams.cached()!!.origin)
        assertEquals(0, exams.writes)
    }

    @Test fun overlappingReadsShareOneRequestWithoutBlockingLocalReads() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        var calls = 0
        exams.snapshot = AcademicSnapshot(emptyList(), 1L)
        examRead = {
            calls++
            entered.complete(Unit)
            gate.await()
            listOf(ExamGroup(true, emptyList(), listOf("end")), ExamGroup(false, emptyList(), emptyList()))
        }
        val first = async { reader.exams.refresh() }
        entered.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) { reader.exams.refresh() }
        assertEquals(1L, reader.exams.cached()!!.fetchedAt)
        assertEquals(200L, reader.plan.refresh()!!.fetchedAt)
        gate.complete(Unit)
        val result = first.await()!!
        assertSame(result, second.await())
        assertFalse(result.data.first().finished)
        assertEquals(1, calls)
        assertEquals(1, exams.writes)
        assertEquals(AcademicOrigin.SYNCED, result.origin)
        reader.exams.refresh()
        assertEquals(2, calls)
    }

    @Test fun concurrentFailureIsSharedButDoesNotPoisonManualRetry() = runBlocking {
        var calls = 0
        val gate = CompletableDeferred<Unit>()
        examRead = { calls++; gate.await(); throw IOException() }
        val requests = List(10) {
            async(start = CoroutineStart.UNDISPATCHED) { runCatching { reader.exams.refresh() } }
        }
        gate.complete(Unit)
        requests.forEach { assertTrue(it.await().exceptionOrNull() is IOException) }
        assertEquals(1, calls)
        examRead = { calls++; emptyList() }
        assertNotNull(reader.exams.refresh())
        assertEquals(2, calls)
    }

    @Test fun overlappingColdLoadsShareDiskAndRemoteButDeliverEachWindowsCachedState() = runBlocking {
        val cold = CompletableDeferred<Unit>()
        val old = AcademicSnapshot<List<ExamGroup>>(emptyList(), 100L)
        exams.snapshot = old
        exams.beforeRead = { cold.await() }
        var requests = 0
        examRead = { requests++; emptyList() }
        val seen = Array(3) { mutableListOf<Long>() }
        val loads = seen.map { window ->
            async(start = CoroutineStart.UNDISPATCHED) { reader.exams.load { window += it.fetchedAt } }
        }
        assertEquals(1, exams.reads)
        assertEquals(0, requests)
        assertNotNull(reader.plan.refresh())
        assertEquals(0, grades.reads)
        cold.complete(Unit)
        val first = loads.first().await()
        loads.forEach { assertSame(first, it.await()) }
        seen.forEach { assertEquals(listOf(100L), it) }
        assertEquals(1, requests)
        assertEquals(1, exams.writes)
        assertEquals(1, exams.reads)
    }

    @Test fun concurrentLocalRestoresShareOneDiskReadWithoutWaitingForNetwork() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val slow = CompletableDeferred<Unit>()
        examRead = { slow.await(); emptyList() }
        val old = async(start = CoroutineStart.UNDISPATCHED) { reader.exams.refresh() }
        exams.revision++
        exams.snapshot = AcademicSnapshot(emptyList(), 33L)
        exams.beforeRead = { gate.await() }
        val windows = List(3) { async(start = CoroutineStart.UNDISPATCHED) { reader.exams.cached() } }
        gate.complete(Unit)
        windows.forEach { assertEquals(33L, it.await()?.fetchedAt) }
        slow.complete(Unit)
        assertEquals(33L, old.await()?.fetchedAt)
        assertEquals(2, exams.reads) // One before the restore, one after.
        assertEquals(0, exams.writes)
    }

    @Test fun waitingLocalWindowTakesOverAfterOwnerCancellation() = runBlocking {
        exams.snapshot = AcademicSnapshot(emptyList(), 64L)
        exams.beforeRead = { if (exams.reads == 1) kotlinx.coroutines.awaitCancellation() }
        val first = async(start = CoroutineStart.UNDISPATCHED) { reader.exams.cached() }
        val next = async(start = CoroutineStart.UNDISPATCHED) { reader.exams.cached() }
        first.cancel()
        assertEquals(64L, next.await()?.fetchedAt)
        assertEquals(2, exams.reads)
    }

    @Test fun revokeBetweenEmptyDiskReadAndNetworkStopsOnlyTheRevokedWindow() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        exams.beforeRead = { gate.await() }
        var allowed = true
        var calls = 0
        examRead = { calls++; emptyList() }
        val owner = async(start = CoroutineStart.UNDISPATCHED) {
            reader.exams.load(onlineAllowed = { allowed }) {}
        }
        val other = async(start = CoroutineStart.UNDISPATCHED) { reader.exams.refresh() }
        allowed = false
        gate.complete(Unit)
        assertTrue(runCatching { owner.await() }.exceptionOrNull() is CancellationException)
        assertEquals(200L, other.await()?.fetchedAt)
        assertEquals(1, calls)
        assertEquals(1, exams.writes)
    }

    @Test fun soleConsumerLosesPermissionDuringLookupWithoutStartingNetwork() = runBlocking {
        var allowed = true
        var calls = 0
        exams.beforeRead = { allowed = false }
        examRead = { calls++; emptyList() }
        val attempt = runCatching { reader.exams.load(onlineAllowed = { allowed }) {} }
        assertTrue(attempt.exceptionOrNull() is CancellationException)
        assertEquals(0, calls)
        assertEquals(0, exams.writes)
    }

    @Test fun restoreWhileResolvingTheServiceCannotAdmitANewRefresh() = runBlocking {
        val admitted = exams.revision
        exams.revision++
        exams.snapshot = AcademicSnapshot(emptyList(), 25L)
        var calls = 0
        examRead = { calls++; emptyList() }
        val restored = reader.exams.load(admitted) { fail("old window") }
        assertEquals(25L, restored?.fetchedAt)
        assertEquals(0, calls)
        assertEquals(0, exams.writes)
        assertEquals(200L, reader.exams.load(exams.revision) {}?.fetchedAt)
        assertEquals(1, calls)
    }

    @Test fun interveningRestoreDuringColdReadNeverStartsAnOnlineUpdate() = runBlocking {
        val cold = CompletableDeferred<Unit>()
        exams.beforeRead = { cold.await() }
        examRead = { error("superseded") }
        val loads = List(2) {
            async(start = CoroutineStart.UNDISPATCHED) { reader.exams.load { error("obsolete interim result") } }
        }
        exams.revision++
        exams.snapshot = AcademicSnapshot(emptyList(), 300L)
        cold.complete(Unit)
        loads.forEach { assertSame(exams.snapshot, it.await()) }
        assertEquals(0, exams.writes)
    }

    @Test fun aFailedColdReadReleasesWaitersAndARetryCanAcquireTheSection() = runBlocking {
        val cold = CompletableDeferred<Unit>()
        exams.beforeRead = { cold.await() }
        exams.readFailure = CancellationException()
        val requests = List(2) {
            async(start = CoroutineStart.UNDISPATCHED) { runCatching { reader.exams.load {} } }
        }
        cold.complete(Unit)
        requests.forEach { assertTrue(it.await().exceptionOrNull() is CancellationException) }
        exams.readFailure = null
        assertNotNull(reader.exams.refresh())
    }

    @Test fun aLiveWindowTakesOverAfterTheOwnerIsCancelled() = runBlocking {
        var calls = 0
        val gate = CompletableDeferred<Unit>()
        examRead = { if (++calls == 1) gate.await(); emptyList() }
        val owner = async(start = CoroutineStart.UNDISPATCHED) { reader.exams.refresh() }
        val waiter = async(start = CoroutineStart.UNDISPATCHED) { reader.exams.refresh() }
        owner.cancel()
        assertNotNull(waiter.await())
        assertEquals(2, calls)
        assertEquals(1, exams.writes)
    }

    @Test fun waitingWindowDoesNotRestartAnOldRequestAfterRestoreAndCancellation() = runBlocking {
        var calls = 0
        val gate = CompletableDeferred<Unit>()
        examRead = { if (++calls == 1) gate.await(); emptyList() }
        val first = async(start = CoroutineStart.UNDISPATCHED) { reader.exams.refresh() }
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { reader.exams.refresh() }
        val restored = AcademicSnapshot<List<ExamGroup>>(emptyList(), 300L)
        exams.revision++
        exams.snapshot = restored
        first.cancel()
        gate.complete(Unit)
        assertSame(restored, waiting.await())
        assertEquals(1, calls)
        assertEquals(0, exams.writes)
    }

    @Test fun restoredSnapshotWinsEvenWhileACompletedResultIsQueuedForAnotherWindow() = runBlocking {
        val queue = java.util.ArrayDeque<Runnable>()
        val dispatch = object : kotlinx.coroutines.CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                queue.addLast(block)
            }
        }
        val gate = CompletableDeferred<Unit>()
        examRead = { gate.await(); emptyList() }
        val first = async(start = CoroutineStart.UNDISPATCHED) { reader.exams.refresh() }
        val waiting = async(dispatch, start = CoroutineStart.UNDISPATCHED) { reader.exams.refresh() }
        gate.complete(Unit)
        assertEquals(200L, first.await()!!.fetchedAt)
        assertTrue(queue.isNotEmpty())
        val restored = AcademicSnapshot<List<ExamGroup>>(emptyList(), 300L)
        exams.revision++
        exams.snapshot = restored
        while (queue.isNotEmpty()) queue.removeFirst().run()
        assertSame(restored, waiting.await())
        assertEquals(1, exams.writes)
    }

    @Test fun restoreWinsOverOlderRefreshDuringSaveAndInvalidatesMemory() = runBlocking {
        val old = reader.exams.refresh()
        val restored = AcademicSnapshot<List<ExamGroup>>(emptyList(), 300L)
        exams.beforeSave = { exams.revision++; exams.snapshot = restored }
        assertSame(old, reader.exams.cached())
        assertSame(restored, reader.exams.refresh())
        assertSame(restored, reader.exams.cached())
        assertEquals(1, exams.writes)
    }

    @Test fun closingAWindowAfterCommitDoesNotMaskTheWriteWithAnOldSnapshot() = runBlocking {
        exams.snapshot = AcademicSnapshot(emptyList(), 1L)
        assertEquals(1L, reader.exams.cached()!!.fetchedAt)
        val committed = CompletableDeferred<Unit>()
        exams.afterSave = { committed.complete(Unit); kotlinx.coroutines.awaitCancellation() }
        val owner = async { reader.exams.refresh() }
        committed.await()
        owner.cancel()
        owner.join()
        assertEquals(200L, reader.exams.cached()!!.fetchedAt)
    }

    @Test fun closingAfterCommitHandsTheResultToOtherWindowsWithoutASecondWrite() = runBlocking {
        val committed = CompletableDeferred<Unit>()
        var calls = 0
        examRead = { calls++; emptyList() }
        exams.afterSave = {
            if (exams.writes == 1) {
                committed.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }
        }
        val owner = async { reader.exams.refresh() }
        committed.await()
        val waiter = async(start = CoroutineStart.UNDISPATCHED) { reader.exams.refresh() }
        owner.cancel()
        assertEquals(AcademicOrigin.SYNCED, waiter.await()?.origin)
        assertEquals(1, exams.writes)
        assertEquals(1, calls)
    }

    @Test fun failedRefreshAfterRestoreUsesTheRestoredValue() = runBlocking {
        reader.exams.refresh()
        examRead = {
            exams.revision++
            exams.snapshot = AcademicSnapshot(emptyList(), 300L)
            throw IOException()
        }
        assertEquals(300L, reader.exams.refresh()!!.fetchedAt)
    }

    @Test fun partialGradesReuseOnlyMatchingTermsAndKeepTheirIssueFlag() = runBlocking {
        val grade = Grade("A", "95", true, "2", "", emptyMap())
        val old = GradeTerm("旧学期", listOf(grade), "10")
        grades.snapshot = AcademicSnapshot(listOf(old), 90L)
        onlineGrades = listOf(
            GradeTerm("旧学期", emptyList(), "11", "error"),
            GradeTerm("不同名字", emptyList(), "10", "error"),
            GradeTerm("新学期", listOf(grade), "12"),
        )
        val data = reader.grades.refresh()!!.data
        assertTrue(data[0].entries.isEmpty())
        assertSame(old.gpa, data[1].gpa)
        assertNotNull(grades.snapshot!!.data[1].problem)
        assertNull(data[2].problem)
        onlineGrades = listOf(GradeTerm("旧学期", emptyList(), "10"))
        assertTrue(reader.grades.refresh()!!.data.single().entries.isEmpty())
    }

    @Test fun damagedStorageDoesNotHideNewDataOrPretendToHaveSaved() = runBlocking {
        plan.readFailure = IOException("corrupt")
        plan.saveFailure = IOException("full")
        assertNull(reader.plan.cached())
        val fresh = reader.plan.refresh()!!
        assertEquals(AcademicOrigin.UNSAVED, fresh.origin)
        assertSame(fresh, reader.plan.cached())
        assertNull(plan.snapshot)
    }

    @Test fun transportErrorDoesNotReplaceTheSnapshot() = runBlocking {
        exams.snapshot = AcademicSnapshot(emptyList(), 9L)
        examRead = { throw IOException("offline") }
        assertTrue(runCatching { reader.exams.refresh() }.exceptionOrNull() is IOException)
        assertEquals(9L, reader.exams.cached()!!.fetchedAt)
        assertEquals(0, exams.writes)
    }

    @Test fun cancellationIsNotAReadMissOrAStorageWarning() = runBlocking {
        exams.readFailure = CancellationException()
        assertTrue(runCatching { reader.exams.cached() }.exceptionOrNull() is CancellationException)
        plan.saveFailure = CancellationException()
        assertTrue(runCatching { reader.plan.refresh() }.exceptionOrNull() is CancellationException)
        assertNull(reader.plan.cached())
    }
}
