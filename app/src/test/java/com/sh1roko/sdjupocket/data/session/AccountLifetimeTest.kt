package com.sh1roko.sdjupocket.data.session

import com.sh1roko.sdjupocket.data.remote.atrust.ManualCookieStore
import com.sh1roko.sdjupocket.data.remote.mportal.PersistentCookieJar
import com.sh1roko.sdjupocket.isHostProcess
import com.sh1roko.sdjupocket.widget.widgetPrivacy
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class AccountLifetimeTest {
    @Test fun everyWindowObservesRotationEvenIfIdentityReplacementFails() = runBlocking {
        val accounts = AccountLifetime()
        fun observe() = async(start = CoroutineStart.UNDISPATCHED) { accounts.generations.take(3).toList() }
        val first = observe()
        val second = observe()
        val initial = accounts.generation
        val login = accounts.rotate(initial) {}
        yield()
        assertThrows(IllegalStateException::class.java) { accounts.rotate(login) { error("partial logout") } }
        assertThrows(CancellationException::class.java) { accounts.rotate(initial) {} }
        withTimeout(5000) {
            val expected = listOf(initial, login, login + 1)
            assertEquals(expected, first.await())
            assertEquals(expected, second.await())
        }
        assertEquals(login + 1, accounts.generations.value)
    }

    private val jwgl = SessionManager.Scope.JWGL

    @Test fun delayedResultsCannotWriteAfterSwitchEvenWhenSameOwnerReturns() = runBlocking {
        val accounts = AccountLifetime()
        var owner = "A"
        val published = mutableListOf<String>()
        val initial = accounts.generation
        val release = CompletableDeferred<Unit>()
        fun delayed() = async(start = CoroutineStart.UNDISPATCHED) {
            val expected = accounts.generation
            release.await()
            runCatching { accounts.commit(expected) { published.add(owner) } }.exceptionOrNull()
        }
        val first = delayed()
        val b = accounts.rotate(initial) { owner = "B" }
        val second = delayed()
        val next = accounts.rotate(b) { owner = "A" }
        release.complete(Unit)
        assertTrue(first.await() is CancellationException)
        assertTrue(second.await() is CancellationException)
        accounts.commit(next) { published.add(owner) }
        assertEquals(listOf("A"), published)
        assertTrue(runCatching { accounts.rotate(initial) { fail("stale login") } }.isFailure)
        assertEquals(next, accounts.generation)
    }

    @Test fun cleanupErrorsStillCancelTasksAndCloseOldWrites() = runBlocking {
        val accounts = AccountLifetime()
        val old = accounts.generation
        val task = accounts.scope(old).launch(start = CoroutineStart.UNDISPATCHED) { awaitCancellation() }
        val steps = mutableListOf<String>()
        val ok = cleanAccount(
            { accounts.rotate(old) { throw IOException("offline") } },
            { steps += "credentials" },
            { throw CancellationException("service timed out") },
            { steps += "widgets" },
        )
        assertFalse(ok)
        assertTrue(task.isCancelled)
        assertTrue(runCatching { accounts.commit(old) { fail("revoked") } }.isFailure)
        assertEquals(listOf("credentials", "widgets"), steps)
    }

    @Test fun delayedCookiesAreRejectedAfterReactivation() = runBlocking {
        val url = "https://example.invalid/".toHttpUrl()
        val cookie = Cookie.Builder().hostOnlyDomain(url.host).name("sample").value("demo").build()
        val portal = PersistentCookieJar()
        val epay = ManualCookieStore(null)
        val previous = epay.currentGeneration()
        withContext(portal.requestContext(portal.currentGeneration())) {
            portal.clear()
            epay.clear()
            portal.saveFromResponse(url, listOf(cookie))
            epay.save(url.host, listOf("sample=demo"), previous)
            assertTrue(runCatching { epay.cookieHeader(url.host, previous) }.isFailure)
        }
        assertTrue(portal.loadForRequest(url).isEmpty())
        assertNull(epay.cookieHeader(url.host))
        val login = PersistentCookieJar()
        login.saveFromResponse(url, listOf(cookie))
        assertTrue(portal.loadForRequest(url).isEmpty())
        portal.replaceFrom(login)
        assertEquals(listOf(cookie), portal.loadForRequest(url))
    }

    @Test fun renewalIsSharedPerDomainAndLateFailuresReuseTheNewRevision() = runBlocking {
        val accounts = AccountLifetime()
        val renewals = Renewals(accounts)
        val generation = accounts.generation
        val attempts = AtomicInteger()
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val old = renewals.revision(jwgl, generation)
        suspend fun renew() = renewals.refresh(jwgl, generation, old, { true }) {
            attempts.incrementAndGet()
            entered.complete(Unit)
            gate.await()
        }
        withTimeout(5000) {
            val requests = List(20) { async(start = CoroutineStart.UNDISPATCHED) { renew() } }
            entered.await()
            requests.first().cancelAndJoin()
            renewals.refresh(SessionManager.Scope.EPAY, generation, null, { false }) {}
            gate.complete(Unit)
            requests.drop(1).awaitAll()
            renew()
        }
        assertEquals(1, attempts.get())
        assertEquals(1L, renewals.revision(jwgl, generation))
        assertEquals(0L, renewals.revision(SessionManager.Scope.MPORTAL, generation))
    }

    @Test fun switchingDuringRenewalDoesNotBlockNextLogin() = runBlocking {
        val accounts = AccountLifetime()
        val renewals = Renewals(accounts)
        val initial = accounts.generation
        val entered = CompletableDeferred<Unit>()
        val old = async {
            runCatching {
                renewals.refresh(jwgl, initial, null, { false }) {
                    entered.complete(Unit)
                    awaitCancellation()
                }
            }
        }
        withTimeout(5000) {
            entered.await()
            val next = accounts.rotate(initial) {}
            renewals.refresh(jwgl, next, null, { false }) {}
            assertTrue(old.await().exceptionOrNull() is CancellationException)
            assertEquals(1L, renewals.revision(jwgl, next))
        }
    }

    @Test fun expiredRequestRetriesOnceAndCancellationNeverRetries() = runBlocking {
        val accounts = AccountLifetime()
        val renewals = Renewals(accounts)
        var calls = 0
        var refreshes = 0
        suspend fun request(error: Exception) = runCatching {
            renewals.execute(jwgl, accounts.generation, { true }, { refreshes++ }) {
                calls++
                throw error
            }
        }
        assertTrue(request(IOException()).exceptionOrNull() is IOException)
        assertTrue(request(CancellationException()).exceptionOrNull() is CancellationException)
        assertEquals(3, calls)
        assertEquals(1, refreshes)
    }

    @Test fun timeoutLeavesNoPublishedSession() = runBlocking {
        var saved = false
        val error = runCatching {
            timedLogin<Unit>(50) { awaitCancellation() }
            saved = true
        }.exceptionOrNull()
        assertTrue(error is SocketTimeoutException)
        assertFalse(saved)
    }

    @Test fun lockAndProcessBoundariesAreIndependentOfActivity() {
        val id = "com.example.pocket"
        assertTrue(isHostProcess(id, id))
        assertFalse(isHostProcess("github.ryf5584.weappdev", id))
        assertFalse(isHostProcess(null, id))
        assertNull(widgetPrivacy(false, true, true))
        assertNotNull(widgetPrivacy(true, true, true))
        assertNotNull(widgetPrivacy(false, false, true))
        assertNotNull(widgetPrivacy(false, true, false))
    }
}
