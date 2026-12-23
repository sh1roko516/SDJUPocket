package com.sh1roko.sdjupocket.ui.viewmodel

import com.sh1roko.sdjupocket.data.repository.CardRange
import com.sh1roko.sdjupocket.data.repository.CardRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageInteractionTest {
    @Test
    fun acceptsOnlySixAsciiDigitsAndPreservesLeadingZeroes() {
        assertEquals("001234", validatedRoomNumber(" 001234 "))
        listOf("", "12345", "1234567", "１２３４５６", "12 345", "01234A").forEach {
            assertNull(validatedRoomNumber(it))
        }
    }

    @Test
    fun paginationWaitsForTheCurrentReadAndRequiresExplicitRetryAfterFailure() {
        val ready = CardUiState(transactions = CardRepository.TransactionPage(CardRange.ThisWeek, total = 1))
        assertTrue(ready.canLoadMore)
        assertFalse(ready.copy(loading = true).canLoadMore)
        assertFalse(ready.copy(readingTransactions = true).canLoadMore)
        assertFalse(ready.copy(transactionError = true).canLoadMore)
        assertFalse(CardUiState().canLoadMore)
    }
}
