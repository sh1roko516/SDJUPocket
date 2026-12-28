package com.sh1roko.sdjupocket.features.study

import com.sh1roko.sdjupocket.contracts.study.*
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class StudyQueriesTest {
    private val now = Instant.ofEpochMilli(1700000000000)
    private val work = StudyAssignment("任务", "原名", "1", now.plusSeconds(3600), false, "id")
    private val exam = StudyExam("期中", "课程", "10:00", "未开始")
    private val courses = mapOf("1" to "全名")
    private var queryWork: suspend () -> List<StudyAssignment> = { listOf(work) }
    private var queryCourses: suspend () -> Map<String, String> = { courses }
    private var queryExams: suspend (Map<String, String>) -> List<StudyExam> = { listOf(exam) }
    private var opens = 0
    private val source = StudySource {
        opens++
        object : StudyRequests {
            override suspend fun assignments() = queryWork()
            override suspend fun courses() = queryCourses()
            override suspend fun exams(courses: Map<String, String>) = queryExams(courses)
        }
    }
    private val saved = mutableListOf<List<StudyAssignment>?>()
    private var failToSave = false
    private val reminders = object : StudyReminderStore {
        override suspend fun begin() = StudyReminderUpdate { items, at ->
            if (failToSave) throw IOException("full")
            assertEquals(now.toEpochMilli(), at)
            saved += items
        }
        override suspend fun read(now: Long) = listOf(StudyDeadline("hash", now + 1))
    }
    private val service = StudyQueries(source, reminders) { now }

    @Test fun localReadDoesNotOpenStudySource() = runBlocking {
        assertEquals("hash", service.deadlines(42L)!!.single().key)
        assertNull(StudyQueries(source, null).deadlines(42L))
        assertEquals(0, opens)
    }

    @Test fun publishesHomeworkThenCourseNamesBeforeSlowExams() = runBlocking {
        val names = CompletableDeferred<Unit>()
        val exams = CompletableDeferred<Unit>()
        val early = CompletableDeferred<StudyProgress>()
        val enriched = CompletableDeferred<StudyProgress>()
        queryCourses = { names.await(); courses }
        queryExams = { assertEquals(courses, it); exams.await(); listOf(exam) }
        val batch = async {
            service.refresh(true, true, { error("no login") }) {
                if (it.courses == null) early.complete(it) else enriched.complete(it)
            }
        }
        withTimeout(5_000) {
            val first = early.await()
            assertEquals(work, first.assignments(null)!!.single())
            assertEquals(listOf(work), saved.single())
            names.complete(Unit)
            val mapped = enriched.await()
            assertEquals("全名", mapped.assignments(null)!!.single().course)
            assertEquals(first.fetchedAt, mapped.fetchedAt)
            assertFalse(batch.isCompleted)
            exams.complete(Unit)
            assertSame(exam, batch.await().batch!!.exams.getOrThrow().single())
        }
    }

    @Test fun examsCanClearOldResultsWhileHomeworkIsStillPending() = runBlocking {
        val allowHomework = CompletableDeferred<Unit>()
        val first = CompletableDeferred<StudyProgress>()
        queryWork = { allowHomework.await(); listOf(work) }
        queryExams = { assertEquals(courses, it); emptyList() }
        val batch = async {
            service.refresh(true, true, { error("no login") }) { first.complete(it) }
        }
        withTimeout(5_000) {
            val update = first.await()
            assertEquals(emptyList<StudyExam>(), update.exams)
            assertNull(update.homework)
            assertNull(update.fetchedAt)
            assertFalse(batch.isCompleted)
            assertTrue(saved.isEmpty())
            allowHomework.complete(Unit)
            assertEquals(listOf(work), batch.await().batch!!.homework.getOrThrow())
        }
    }

    @Test fun usableExamsArePublishedBeforeRetryingAnExpiredSibling() = runBlocking {
        var published: List<StudyExam>? = null
        queryWork = { throw StudySignInRequired() }
        val response = service.refresh(true, true, {
            assertEquals(listOf(exam), published)
            queryWork = { listOf(work) }
            queryExams = { throw IOException() }
            StudyRenewal.SUCCESS
        }) { update -> update.exams?.let { published = it } }
        assertEquals(listOf(exam), published)
        assertTrue(response.batch!!.homework.isSuccess)
        assertTrue(response.batch!!.exams.isFailure)
        assertFalse(response.pauseRenewal)
    }

    @Test fun homeworkFailureInvalidatesRemindersButKeepsOtherResults() = runBlocking {
        queryWork = { throw IOException() }
        val result = service.refresh(true, true, { error("no login") }) {
            assertEquals("全名", it.assignments(listOf(work))!!.single().course)
            assertNull(it.fetchedAt)
        }.batch!!
        assertNull(saved.single())
        assertTrue(result.homework.isFailure)
        assertEquals(exam, result.exams.getOrThrow().single())
    }

    @Test fun courseFailureStillRequestsExamsAndOptionalStoreFailureDoesNotHideWork() = runBlocking {
        failToSave = true
        queryCourses = { throw StudyPageChangedException() }
        queryExams = { assertTrue(it.isEmpty()); listOf(exam) }
        val result = service.refresh(true, true, { error("no login") }) {}.batch!!
        assertTrue(result.courses.isFailure)
        assertEquals(listOf(work), result.homework.getOrThrow())
        assertEquals(listOf(exam), result.exams.getOrThrow())
    }

    @Test fun failedRenewalDoesNotHideTheWorkingList() = runBlocking {
        queryWork = { throw StudySignInRequired() }
        val failed = service.refresh(true, true, { StudyRenewal.RETRY_LATER }) {}
        val result = failed.batch!!
        assertFalse(failed.pauseRenewal)
        assertTrue(result.expired)
        assertFalse(result.bothListsExpired)
        assertEquals(listOf(exam), result.exams.getOrThrow())
        assertEquals(1, opens)
        val retried = service.refresh(true, true, {
            queryWork = { listOf(work) }
            StudyRenewal.SUCCESS
        }) {}
        assertFalse(retried.pauseRenewal)
        assertTrue(retried.batch!!.homework.isSuccess)
    }

    @Test fun restoredCredentialsShareTransientFailureWithWaitingWindows() = runBlocking {
        val allow = CompletableDeferred<Unit>()
        var calls = 0
        val rounds = List(2) {
            async(start = CoroutineStart.UNDISPATCHED) {
                service.refresh(false, true, { calls++; allow.await(); StudyRenewal.RETRY_LATER }) {}
            }
        }
        allow.complete(Unit)
        for (round in rounds) {
            val response = round.await()
            assertEquals(StudyRenewal.RETRY_LATER, response.renewal)
            assertFalse(response.pauseRenewal)
            assertNull(response.batch)
        }
        assertEquals(1, calls)
        assertEquals(0, opens)
    }

    @Test fun onlyVerificationOrRepeatedExpiryPausesAutomaticLogin() = runBlocking {
        queryWork = { throw StudySignInRequired() }
        val verification = service.refresh(true, true, { StudyRenewal.VERIFICATION }) {}
        assertTrue(verification.pauseRenewal)
        assertNotNull(verification.batch)
        val repeated = service.refresh(true, true, { StudyRenewal.SUCCESS }) {}
        assertTrue(repeated.pauseRenewal)
    }

    @Test fun twoConcurrentExpirationsOnlyAuthorizeOnceAndBothReopen() = runBlocking {
        val allow = CompletableDeferred<Unit>()
        var calls = 0
        var loggedIn = false
        queryWork = { if (!loggedIn) throw StudySignInRequired() else listOf(work) }
        val rounds = List(2) {
            async {
                service.refresh(true, true, {
                    calls++
                    allow.await()
                    loggedIn = true
                    StudyRenewal.SUCCESS
                }) {}
            }
        }
        withTimeout(5_000) {
            while (calls == 0 || saved.size != 2) yield()
            allow.complete(Unit)
            for (round in rounds) assertEquals(listOf(work), round.await().batch!!.homework.getOrThrow())
        }
        assertEquals(1, calls)
        assertEquals(4, opens)
    }

    @Test fun cancelledHomeworkDoesNotPublishOrTriggerLogin() = runBlocking {
        queryWork = { throw CancellationException() }
        val error = runCatching {
            service.refresh(true, true, { error("no login") }) { error("no progress") }
        }.exceptionOrNull()
        assertTrue(error is CancellationException)
        assertTrue(saved.isEmpty())
    }
}
