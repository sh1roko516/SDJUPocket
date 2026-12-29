package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.contracts.card.CardData
import com.sh1roko.sdjupocket.data.model.CardPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentCardSyncTest {
    private val pending = mutableMapOf<String, Boolean>()
    private fun reader() = RecentCardSync({ pending[it] == true }) { account, retry -> pending[account] = retry }
    private val partial = CardPayload(15.0, "2026-11-02", emptyList(), transactionsUpdated = false)
    private val data = CardData(available = true, balance = partial.balance)

    @Test fun partialResultSurvivesBackfillAndRestartWithoutAffectingAnotherAccount() {
        assertTrue(reader().record("A", partial))
        val sync = reader()
        assertFalse(sync.record("A", partial))
        val backfilled = sync.annotate("A", data.copy(transactionCount = 20))
        assertEquals(20, backfilled.transactionCount)
        assertEquals(partial.balance, backfilled.balance)
        assertTrue(backfilled.recentPending)
        assertNotNull(backfilled.message)
        assertTrue(sync.needsFetch("A", force = false, hasBalance = true))
        assertFalse(sync.needsFetch("B", force = false, hasBalance = true))
        assertNull(sync.annotate("B", data).message)
    }

    @Test fun successfulEmptyStatementClearsWarningAndDoesNotLoop() {
        val sync = reader()
        val empty = partial.copy(transactionsUpdated = true)
        assertFalse(sync.record("A", empty))
        assertTrue(sync.record("A", partial))
        assertTrue(sync.record("A", empty))
        assertFalse(sync.annotate("A", data).recentPending)
        assertNull(sync.annotate("A", data).message)
        assertFalse(sync.needsFetch("A", force = false, hasBalance = true))
        assertTrue(sync.needsFetch("A", force = true, hasBalance = true))
        assertTrue(sync.needsFetch("A", force = false, hasBalance = false))
    }
}
