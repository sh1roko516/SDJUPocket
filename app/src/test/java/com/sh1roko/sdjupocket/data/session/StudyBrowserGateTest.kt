package com.sh1roko.sdjupocket.data.session

import org.junit.Assert.*
import org.junit.Test

class StudyBrowserGateTest {
    @Test fun staleWindowCannotReleaseAnotherWindowsWebProfile() {
        val gate = StudyBrowserGate()
        val first = Any()
        val second = Any()
        assertTrue(gate.acquire(first))
        assertFalse(gate.acquire(second))
        gate.release(first)
        assertTrue(gate.acquire(second))
        gate.release(first)
        assertTrue(gate.owns(second))
        assertFalse(gate.owns(first))
    }

    @Test fun delayedCookieCleanupOwnsTheGateAndCannotReleaseANewerWindow() {
        val gate = StudyBrowserGate()
        val first = Any()
        val second = Any()
        lateinit var finish: () -> Unit
        assertTrue(gate.acquire(first))
        gate.clear(first) { finish = it }
        gate.release(first)
        assertFalse(gate.acquire(second))
        finish()
        assertTrue(gate.acquire(second))
        finish()
        assertTrue(gate.owns(second))
        gate.clear(second) { throw IllegalStateException("WebView unavailable") }
        assertTrue(gate.acquire(first))
    }
}
