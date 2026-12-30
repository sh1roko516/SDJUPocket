package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.contracts.study.StudySignInRequired
import com.sh1roko.sdjupocket.dev.learning.LearningData
import com.sh1roko.sdjupocket.dev.learning.LearningSection
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RenewalTest {
    @Test fun anEmptyAssignmentPageAloneCannotAuthenticateACandidate() {
        val partial = LearningData(1L, LearningSection("unavailable", null),
            LearningSection("ok", emptyList()), LearningSection("ok", emptyList()))
        assertThrows(IOException::class.java) { partial.requireVerifiedLogin() }
        LearningData(1L, LearningSection("ok", emptyMap()), partial.assignments, partial.exams)
            .requireVerifiedLogin()
    }

    @Test fun onlyExpiredSessionsResubmitAndOnlyOnce() {
        val original = listOf("sample")
        val candidate = listOf("new")
        var count = 0
        suspend fun renew() = candidate.also { count++ }
        assertThrows(IOException::class.java) {
            runBlocking { readWithRenewal(original, ::renew) { throw IOException() } }
        }
        assertEquals(0, count)
        val (result, save) = runBlocking {
            readWithRenewal(original, ::renew) {
                if (it === original) throw StudySignInRequired()
                42
            }
        }
        assertEquals(42, result)
        assertSame(candidate, save)
        assertEquals(1, count)
        assertThrows(StudySignInRequired::class.java) {
            runBlocking { readWithRenewal(original, ::renew) { throw StudySignInRequired() } }
        }
        assertEquals(2, count)
    }
}
