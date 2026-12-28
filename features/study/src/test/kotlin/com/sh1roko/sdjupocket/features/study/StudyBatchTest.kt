package com.sh1roko.sdjupocket.features.study

import com.sh1roko.sdjupocket.contracts.study.StudyRenewal
import com.sh1roko.sdjupocket.contracts.study.StudyBatch
import com.sh1roko.sdjupocket.contracts.study.StudyPageChangedException
import com.sh1roko.sdjupocket.contracts.study.StudySignInRequired
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class StudyBatchTest {
    private val ok = StudyBatch(Result.success(emptyList()), Result.success(emptyMap()), Result.success(emptyList()))
    private val expired = StudyBatch(
        Result.failure(StudySignInRequired()), Result.failure(StudySignInRequired()), Result.failure(StudySignInRequired()),
    )
    private val calls = mutableListOf<String>()

    private fun sync(
        linked: Boolean = true,
        enabled: Boolean = true,
        authorized: Boolean = true,
        first: StudyBatch = expired,
        retry: StudyBatch = ok,
    ) = runBlocking {
        var reads = 0
        loadStudyBatch(
            linked, enabled,
            fetch = { calls += "read"; if (reads++ == 0) first else retry },
            renew = { calls += "login"; if (authorized) StudyRenewal.SUCCESS else StudyRenewal.VERIFICATION },
        ).batch
    }

    @Test fun concurrentExpiryRenewsOnceAndReplaysOnce() {
        assertSame(ok, sync())
        assertEquals(listOf("read", "login", "read"), calls)
    }

    @Test fun secondExpiryStops() {
        assertSame(expired, sync(retry = expired))
        assertEquals(listOf("read", "login", "read"), calls)
    }

    @Test fun importedPasswordSignsInBeforeReading() {
        assertSame(expired, sync(linked = false))
        assertEquals(listOf("login", "read"), calls)
    }

    @Test fun courseExpiryAloneRenews() {
        val partial = StudyBatch(ok.homework, expired.courses, ok.exams)
        assertFalse(partial.bothListsExpired)
        assertSame(ok, sync(first = partial))
        assertEquals(listOf("read", "login", "read"), calls)
    }

    @Test fun networkAndParsingFailuresNeverSubmitCredentials() {
        val batch = StudyBatch(Result.failure(IOException()), ok.courses, Result.failure(StudyPageChangedException()))
        assertSame(batch, sync(first = batch))
        assertEquals(listOf("read"), calls)
    }

    @Test fun pausedOrManualSessionCannotAutoLogin() {
        assertSame(expired, sync(enabled = false))
        assertNull(sync(linked = false, enabled = false))
        assertEquals(listOf("read"), calls)
    }

    @Test fun deniedLoginDoesNotRetry() {
        assertNull(sync(authorized = false))
        assertEquals(listOf("read", "login"), calls)
    }
}
