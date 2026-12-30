package com.sh1roko.sdjupocket.dev.login

import com.sh1roko.sdjupocket.adapters.chaoxing.StudyEndpoint
import com.sh1roko.sdjupocket.data.local.StudyCredentials
import com.sh1roko.sdjupocket.data.remote.study.StudyLoginPage
import com.sh1roko.sdjupocket.data.remote.study.StudyWebClient
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LearningLoginTest {
    @get:Rule val dir = TemporaryFolder()
    private val records = mutableMapOf<String, String>()
    private val initial = listOf("hw=one", "courses=one", "", "")
    private val updated = listOf("hw=two", "courses=two", "exams=two", "")
    private val file get() = dir.root.listFiles()!!.single()

    // Opaque tokens stand in for Android Keystore. Only the in-memory test map can open them.
    private fun login(
        seal: (String) -> String = { text -> ("record-" + records.size).also { records[it] = text } },
        submit: suspend (StudyCredentials, () -> Boolean) -> List<String> = { _, _ -> updated },
    ) = LearningLogin(dir.root, seal, { records.getValue(it) }, submit)

    @Test fun passwordSubmissionIsTransientAndRenewalKeepsTheBindingOnlyAfterVerification() = runBlocking {
        var calls = 0
        val host = login { credentials, current ->
            assertTrue(current())
            assertEquals("learner", credentials.account)
            assertEquals(" test密码 ", credentials.password)
            if (++calls == 1) initial else updated
        }
        assertNull(host.renew())
        val first = host.signIn(" learner ", " test密码 ")
        assertEquals(initial, first)
        assertFalse(first.toString().contains("hw="))
        assertNull(host.sessionKey())
        assertEquals(0, dir.root.listFiles()!!.size)
        host.save(first, " learner ", " test密码 ")
        val key = requireNotNull(host.sessionKey())
        assertEquals("record-0", file.readText())
        assertEquals(initial, login().cookies())
        assertTrue(login().hasPassword())

        val next = requireNotNull(host.renew())
        assertEquals(initial, host.cookies())
        host.saveRenewal(next)
        assertEquals(updated, login().cookies())
        assertEquals(key, login().sessionKey())
        assertTrue(login().hasPassword())
        assertThrows(CancellationException::class.java) { host.saveRenewal(next) }
        assertEquals(2, calls)
    }

    @Test fun switchingToWebDropsPasswordAndStaleAttemptsCannotReplaceAnotherBinding() = runBlocking {
        val host = login()
        host.save(initial, "learner", "test")
        val key = host.sessionKey()
        val pendingRenewal = requireNotNull(host.renew())
        val pendingPassword = host.signIn("learner", "test")
        val browser = LearningLogin.webCandidate()
        val pendingWeb = requireNotNull(browser(updated))
        login().save(initial, "learner", "test")
        assertNotEquals(key, host.sessionKey())
        assertNull(browser(updated))
        assertThrows(CancellationException::class.java) { host.saveRenewal(pendingRenewal) }
        assertThrows(CancellationException::class.java) { host.save(pendingPassword, "learner", "test") }
        assertThrows(CancellationException::class.java) { host.save(pendingWeb, null, null) }
        assertEquals(initial, host.cookies())
        val replacement = host.sessionKey()
        host.save(requireNotNull(LearningLogin.webCandidate()(updated)), null, null)
        assertNotEquals(replacement, login().sessionKey())
        assertFalse(login().hasPassword())
        assertEquals(updated, login().cookies())
        assertNull(host.renew())
        host.clear()
        assertNull(login().sessionKey())
        assertNull(login().cookies())
        assertEquals(0, dir.root.listFiles()!!.size)
    }

    @Test fun logoutInvalidatesTheSubmissionEvenBeforeTheBrowserReplies() {
        val host = login { _, current ->
            assertTrue(current())
            login().clear()
            assertFalse(current())
            updated
        }
        host.save(initial, "learner", "test")
        assertThrows(CancellationException::class.java) { runBlocking { host.renew() } }
        assertNull(host.cookies())
        assertFalse(host.hasPassword())
    }

    @Test fun rejectedInputAndFailedWritesLeaveThePreviousRecordIntact() {
        val host = login()
        host.save(initial, null, null)
        val key = host.sessionKey()
        val broken = login(seal = { error("test failure") })
        assertThrows(IOException::class.java) { broken.save(updated, "learner", "test") }
        for (list in listOf(initial.dropLast(1), initial + "", listOf("a", "", "", ""), initial.dropLast(1) + "a\r\nb")) {
            assertThrows(IllegalArgumentException::class.java) { host.save(list, null, null) }
        }
        assertThrows(IllegalArgumentException::class.java) { host.save(updated, null, "test") }
        assertThrows(IllegalArgumentException::class.java) { host.save(updated, "learner", null) }
        assertThrows(IllegalArgumentException::class.java) { host.save(updated, "learner", "x".repeat(21)) }
        assertEquals(key, host.sessionKey())
        assertEquals(initial, host.cookies())
        assertFalse(host.hasPassword())
    }

    @Test fun aDamagedOrUnreadableRecordNeverYieldsPartialCredentials() = runBlocking {
        val host = login()
        host.save(initial, "learner", "test")
        val token = file.readText()
        val before = records.getValue(token)
        for (bad in listOf(before.substringBeforeLast('\u0000'), before + "\u0000", "bad" + before)) {
            records[token] = bad
            assertNull(login().cookies())
            assertNull(login().sessionKey())
            assertFalse(login().hasPassword())
        }
        file.writeText("invalid")
        assertNull(host.renew())
        assertNull(host.sessionKey())
        host.clear()
        assertEquals(0, dir.root.listFiles()!!.size)
    }

    @Test fun captureUsesKnownPathsAndRejectsUnexpectedOriginsForNavigation() {
        val requests = mutableListOf<String>()
        val cookies = StudyWebClient.snapshot { address ->
            requests += address
            if (address == StudyEndpoint.COURSES.address) "courses=one" else null
        }
        assertEquals(
            listOf(StudyEndpoint.HOMEWORK, StudyEndpoint.COURSES, StudyEndpoint.EXAMS, StudyEndpoint.MOBILE_EXAMS)
                .map { it.address }, requests,
        )
        assertEquals(listOf("", "courses=one", "", ""), cookies)
        assertEquals(StudyLoginPage.Kind.FORM, StudyLoginPage.identify(StudyLoginPage.URL))
        assertEquals(StudyLoginPage.Kind.PORTAL, StudyLoginPage.identify(StudyEndpoint.PORTAL))
        for (other in listOf("http://passport2.chaoxing.com/login", "https://chaoxing.com.invalid/login",
            "https://invalid@passport2.chaoxing.com/login", "https://i.chaoxing.com:9000/base", "file:///login")) {
            assertEquals(StudyLoginPage.Kind.BLOCKED, StudyLoginPage.identify(other))
        }
    }
}
