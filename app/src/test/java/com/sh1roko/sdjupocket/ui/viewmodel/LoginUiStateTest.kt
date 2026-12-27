package com.sh1roko.sdjupocket.ui.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Test

class LoginUiStateTest {
    @Test fun clearingOldInputsCannotDiscardALateLoginResult() {
        val state = LoginUiState("student", "fixture", completedGeneration = 3L)
        val completed = LoginUiState(completedGeneration = 3L)
        assertEquals(completed, state.afterConsumption(null))
        assertEquals(completed, state.afterConsumption(1L))
        assertEquals(LoginUiState(), state.afterConsumption(3L))
    }

    @Test fun rotatingBeforeIdentityPublicationKeepsTheFormBusy() {
        val state = LoginUiState("student", "fixture", loading = true)
        assertEquals(LoginUiState(loading = true), state.afterConsumption(null))
    }
}
