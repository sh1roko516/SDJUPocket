package com.sh1roko.sdjupocket.ui.viewmodel

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class PinFlowTest {
    @Test fun lateVerificationCannotChangeOrDisableAfterLeaving() = runBlocking {
        for (mode in listOf(PinMode.VerifyToChange, PinMode.VerifyToDisable)) {
            val result = CompletableDeferred<Boolean>()
            val state = MutableStateFlow(SecurityUiState(pinEnabled = true))
            val flow = PinFlow(state, this, { true }, { withContext(NonCancellable) { result.await() } },
                { fail("unexpected save") }, { fail("unexpected disable") })
            flow.start(mode)
            flow.submit("0123")
            yield()
            flow.cancel()
            flow.start(mode)
            result.complete(true)
            yield()
            assertEquals(mode, state.value.pinMode)
            assertFalse(state.value.busy)
        }
    }

    @Test fun newVisitRequiresVerificationAndCannotReuseFirstEntry() = runBlocking {
        val state = MutableStateFlow(SecurityUiState(pinEnabled = true))
        val saved = mutableListOf<String>()
        val flow = PinFlow(state, this, { true }, { it == "1234" }, { saved += it }, { fail() })
        flow.start(PinMode.Create)
        assertNull(state.value.pinMode)
        repeat(2) {
            flow.start(PinMode.VerifyToChange)
            flow.submit("1234")
            yield()
            assertEquals(PinMode.Create, state.value.pinMode)
            flow.submit("0123")
            assertEquals(PinMode.ConfirmCreate, state.value.pinMode)
            if (it == 0) flow.cancel()
        }
        assertTrue(saved.isEmpty())
        flow.submit("0123")
        flow.cancel()
        flow.start(PinMode.VerifyToChange)
        assertTrue(state.value.busy)
        yield()
        assertEquals(listOf("0123"), saved)
        assertFalse(state.value.busy)
        assertNull(state.value.pinMode)
    }
}
