package com.sh1roko.sdjupocket.data.session

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudyRenewalGateTest {
    @Test fun simultaneousWindowsShareOneFullVerificationAndLaterRefreshCanRetry() = runBlocking {
        val gate = StudyRenewalGate()
        val checking = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        val a = gate.forRound(1) {
            checking.complete(Unit)
            finish.await()
            events.add("saved")
            true
        }
        val first = async { a() }
        checking.await()
        val b = gate.forRound(1) { events.add("expired"); false }
        val second = async { b() }
        finish.complete(Unit)
        assertTrue(first.await())
        assertTrue(second.await())
        assertEquals(listOf("saved"), events)
        assertFalse(gate.forRound(1) { false }())
    }

    @Test fun failureIsSharedOnlyByOverlappingRoundsOfTheSameLogin() = runBlocking {
        val gate = StudyRenewalGate()
        val waiting = gate.forRound(2) { error("overlapping password submission") }
        val other = gate.forRound(3) { true }
        assertFalse(gate.forRound(2) { false }())
        assertFalse(waiting())
        assertTrue(other())
    }

    @Test fun cancelledVerificationDoesNotPoisonTheNextWindow() = runBlocking {
        val gate = StudyRenewalGate()
        val checking = CompletableDeferred<Unit>()
        val waiting = gate.forRound(4) { true }
        val first = async {
            gate.forRound(4) { checking.complete(Unit); kotlinx.coroutines.awaitCancellation() }()
        }
        checking.await()
        first.cancelAndJoin()
        assertTrue(waiting())
    }
}
