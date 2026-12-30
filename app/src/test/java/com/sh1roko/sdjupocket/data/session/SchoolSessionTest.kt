package com.sh1roko.sdjupocket.data.session

import com.sh1roko.sdjupocket.data.remote.SchoolCookieScope
import com.sh1roko.sdjupocket.data.remote.atrust.ManualCookieStore
import com.sh1roko.sdjupocket.data.remote.mportal.PersistentCookieJar
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.school.SchoolSource
import com.sh1roko.sdjupocket.school.SchoolSources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SchoolSessionTest {
    private val other = SchoolSource(SchoolId("harbor"), Unit)
    private val schools = SchoolSources(SchoolSource(SchoolId.Sdju, Unit), other)

    private fun switchAndReturn() {
        assertTrue(schools.select(schools.state.value, other.id))
        assertTrue(schools.select(schools.state.value, SchoolId.Sdju))
    }

    @Test fun sdjuCredentialsAreNeverReusedOnAnotherSchoolOrByARetiredLogin() {
        val visit = schools.state.value
        visit.checkSdjuSession()
        assertTrue(schools.select(visit, other.id))
        assertThrows(CancellationException::class.java) { schools.state.value.checkSdjuSession() }
        assertTrue(schools.select(schools.state.value, SchoolId.Sdju))
        assertThrows(CancellationException::class.java) { visit.checkSdjuSession() }
        schools.state.value.checkSdjuSession()
    }

    @Test fun returningToTheSameSchoolCannotJoinAPreviousRenewal() = runBlocking {
        val accounts = AccountLifetime()
        val generation = accounts.generation
        val renewals = Renewals(accounts)
        val scope = SessionManager.Scope.JWGL
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val first = schools.state.value
        val previous = async {
            runCatching {
                renewals.refresh(scope, generation, null, { false }, first) {
                    entered.complete(Unit)
                    resume.await()
                }
            }
        }
        try {
            withTimeout(5000) {
                entered.await()
                switchAndReturn()
                val next = schools.state.value
                assertEquals(0L, renewals.revision(scope, generation, next))
                renewals.refresh(scope, generation, null, { false }, next) {}
                resume.complete(Unit)
                assertTrue(previous.await().exceptionOrNull() is CancellationException)
                assertEquals(1L, renewals.revision(scope, generation, next))
            }
        } finally {
            resume.complete(Unit)
        }
    }

    @Test fun retiredPortalAndPaymentResponsesCannotOverwriteCurrentCookies() = runBlocking {
        val portal = PersistentCookieJar()
        val payment = ManualCookieStore(null)
        val url = "https://example.invalid/".toHttpUrl()
        fun cookie(value: String) = Cookie.Builder().hostOnlyDomain(url.host).name("sample").value(value).build()
        fun save(value: String) {
            portal.saveFromResponse(url, listOf(cookie(value)))
            payment.save(url.host, listOf("sample=$value"), payment.currentGeneration())
        }
        val first = schools.state.value
        switchAndReturn()
        withContext(SchoolCookieScope.context(schools.state.value)) { save("fresh") }
        withContext(SchoolCookieScope.context(first)) {
            assertTrue(portal.loadForRequest(url).isEmpty())
            assertTrue(runCatching { payment.cookieHeader(url.host) }.isFailure)
            save("stale")
        }
        assertEquals(listOf(cookie("fresh")), portal.loadForRequest(url))
        assertEquals("sample=fresh", payment.cookieHeader(url.host))
    }
}
