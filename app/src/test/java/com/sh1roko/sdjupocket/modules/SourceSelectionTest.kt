package com.sh1roko.sdjupocket.modules

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SourceSelectionTest {
    private fun source(
        id: String,
        eligible: () -> Boolean = { true },
        load: suspend (String) -> String = { "$id:$it" },
    ) = ReadSource(id, eligible, load)

    @Test fun defaultIsDeterministicAndTermCacheIsSeparatedByProviderAndSession() = runBlocking {
        var reads = 0
        val school = source("school") { "school:$it:${++reads}" }
        val other = source("other")
        val first = SourceSelection(listOf(other, school), "school")
        assertEquals(listOf("other", "school"), first.choices)
        assertEquals(0, reads)
        assertEquals("school:spring:1", first.read("spring"))
        assertEquals("school:spring:1", first.read("spring"))
        assertEquals("school:fall:2", first.read("fall"))
        first.select("other", "spring")
        assertEquals("other:fall", first.read("fall"))
        assertEquals("other:spring", first.read("spring"))
        first.close()
        assertTrue(runCatching { first.read("spring") }.exceptionOrNull() is CancellationException)
        val second = SourceSelection(listOf(school, other), "school")
        assertEquals(listOf("school", "other"), second.choices)
        assertEquals("school:spring:3", second.read("spring"))
    }

    @Test fun failedSelectionKeepsPriorChoiceAndRevocationNeverChangesProvider() = runBlocking {
        var available = true
        val school = source("school", { available })
        val broken = source("import") { error("invalid schedule") }
        val registry = SourceSelection(listOf(school, broken), "school")
        registry.read("fall")
        assertTrue(runCatching { registry.select("import", "fall") }.isFailure)
        assertEquals("school", registry.selectedId)
        assertEquals("school:fall", registry.read("fall"))
        available = false
        assertTrue(registry.choices.isEmpty())
        assertTrue(runCatching { registry.read("fall") }.isFailure)
        assertEquals("school", registry.selectedId)
        val missing = SourceSelection(listOf(school), "school", savedId = "uninstalled")
        available = true
        assertTrue(runCatching { missing.read("fall") }.isFailure)
        assertEquals("uninstalled", missing.selectedId)
    }

    @Test fun protectedDefaultCannotBeSubstitutedAndDuplicatesAreRejected() = runBlocking {
        val school = source("school")
        val registry = SourceSelection(listOf(school, source("other")), "school", savedId = "other", fixed = true)
        assertTrue(registry.choices.isEmpty())
        assertTrue(runCatching { registry.select("other", "fall") }.isFailure)
        assertEquals("school:fall", registry.read("fall"))
        assertThrows(IllegalArgumentException::class.java) { SourceSelection(listOf(school, school), "school") }
        Unit
    }

    @Test fun lateReadAndLateSelectionCannotUndoNewerChoices() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val sources = listOf(
            source("school") { if (it == "spring") gate.await(); "campus" },
            source("other") { gate.await(); "other" },
            source("file"),
        )
        val registry = SourceSelection(sources, "school")
        val old = async(start = CoroutineStart.UNDISPATCHED) { registry.read("spring") }
        val switch = async(start = CoroutineStart.UNDISPATCHED) { registry.select("other", "fall") }
        registry.select("file", "fall")
        registry.select("school", "fall")
        gate.complete(Unit)
        assertTrue(runCatching { old.await() }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching { switch.await() }.exceptionOrNull() is CancellationException)
        assertEquals("school", registry.selectedId)
    }

    @Test fun cancellingProbeOrClosingItsOwnerDropsPendingResult() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val registry = SourceSelection(listOf(source("a"), source("b") { gate.await(); "b" }), "a")
        val first = async(start = CoroutineStart.UNDISPATCHED) { registry.select("b", "fall") }
        first.cancelAndJoin()
        assertEquals("a", registry.selectedId)
        val second = async(start = CoroutineStart.UNDISPATCHED) { registry.select("b", "fall") }
        registry.close()
        gate.complete(Unit)
        assertTrue(runCatching { second.await() }.exceptionOrNull() is CancellationException)
        assertEquals("a", registry.selectedId)
    }
}
