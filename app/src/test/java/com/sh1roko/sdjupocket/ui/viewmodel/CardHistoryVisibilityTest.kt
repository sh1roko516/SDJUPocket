package com.sh1roko.sdjupocket.ui.viewmodel

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class CardHistoryVisibilityTest {
    @Test fun hiddenPagesSkipReadsAndCatchUpOnlyOnceOnReturn() = runBlocking {
        withTimeout(5_000) {
            val revisions = MutableStateFlow(7L)
            val viewers = MutableStateFlow(1)
            val reads = mutableListOf<Long>()
            var returns = 0
            val observer = launch {
                observeCardHistory(revisions, viewers, onReturn = {
                    assertEquals(revisions.value, reads.last())
                    returns++
                }) { reads += revisions.value }
            }
            revisions.subscriptionCount.first { it == 1 }
            viewers.value = 0
            revisions.subscriptionCount.first { it == 0 }
            revisions.value = 8
            revisions.value = 9
            assertEquals(emptyList<Long>(), reads)
            assertEquals(0, returns)

            repeat(2) {
                viewers.value = 1
                revisions.subscriptionCount.first { it == 1 }
                viewers.value = 0
                revisions.subscriptionCount.first { it == 0 }
            }
            assertEquals(listOf(9L), reads)
            assertEquals(2, returns)
            observer.cancelAndJoin()
        }
    }

    @Test fun leavingDuringAReadRetriesTheSameRevisionWhenVisibleAgain() = runBlocking {
        withTimeout(5_000) {
            val revisions = MutableStateFlow(0L)
            val viewers = MutableStateFlow(1)
            val started = CompletableDeferred<Unit>()
            val finished = CompletableDeferred<Long>()
            val observer = launch {
                observeCardHistory(revisions, viewers) {
                    if (started.complete(Unit)) awaitCancellation()
                    finished.complete(revisions.value)
                }
            }
            revisions.subscriptionCount.first { it == 1 }
            revisions.value = 1L
            started.await()
            viewers.value = 0
            revisions.subscriptionCount.first { it == 0 }
            viewers.value = 1
            assertEquals(1L, finished.await())
            observer.cancelAndJoin()
        }
    }
}
