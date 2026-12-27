package com.sh1roko.sdjupocket.ui.component.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinInputTest {
    @Test fun fullInputClearsBeforeTheHostReceivesEachPin() {
        val input = PinInput(4)
        val submissions = mutableListOf<String>()
        for (digit in "01239876") {
            input.append(digit) {
                assertEquals(0, input.filled)
                submissions += it
            }
        }
        assertEquals(listOf("0123", "9876"), submissions)
    }

    @Test fun deletionAndCancellationDiscardPartialInput() {
        val input = PinInput(4)
        val submissions = mutableListOf<String>()
        fun enter(digits: String) = digits.forEach { input.append(it) { pin -> submissions += pin } }
        input.delete()
        enter("12x3")
        assertEquals(3, input.filled)
        input.clear()
        enter("49")
        input.delete()
        enter("56")
        assertTrue(submissions.isEmpty())
        enter("7")
        assertEquals(listOf("4567"), submissions)
    }
}
