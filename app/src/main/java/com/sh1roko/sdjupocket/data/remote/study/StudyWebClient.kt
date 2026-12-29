package com.sh1roko.sdjupocket.data.remote.study

import android.webkit.CookieManager
import com.sh1roko.sdjupocket.adapters.chaoxing.ChaoxingStudyRequests
import com.sh1roko.sdjupocket.adapters.chaoxing.StudyEndpoint
import com.sh1roko.sdjupocket.adapters.chaoxing.StudyPage
import com.sh1roko.sdjupocket.contracts.study.StudyAssignment
import com.sh1roko.sdjupocket.contracts.study.StudyExam
import com.sh1roko.sdjupocket.contracts.study.StudyPageChangedException
import com.sh1roko.sdjupocket.contracts.study.StudyRequests
import com.sh1roko.sdjupocket.contracts.study.StudySignInRequired
import com.sh1roko.sdjupocket.core.network.consumeCancellable
import com.sh1roko.sdjupocket.core.storage.DeviceCipher
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import com.sh1roko.sdjupocket.data.remote.defaultCookiesOrNull
import com.sh1roko.sdjupocket.data.session.StudyReadPermit
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

internal val studyTimeZone get() = ChaoxingStudyRequests.timeZone

// Existing encrypted sessions store four slots in this order, independent of enum ordinals.
private val sessionSlots = listOf(
    StudyEndpoint.HOMEWORK, StudyEndpoint.COURSES, StudyEndpoint.EXAMS, StudyEndpoint.MOBILE_EXAMS,
)

internal fun captureStudyCookies(read: (String) -> String?): List<String> =
    sessionSlots.map { read(it.address).orEmpty() }

/** Read-only requests using the session established by the official login page. */
internal class StudyWebClient(
    private val session: SessionStore,
    private val candidate: List<String>? = null,
    private val revision: Long = session.studyRevisions.value,
) : StudyRequests {
    private val owner = session.loginName
    private val generation = session.generation
    private val adapter = ChaoxingStudyRequests(::read)

    private fun checkSession() {
        if (owner != session.loginName || generation != session.generation || revision != session.studyRevisions.value) {
            throw CancellationException("学习通账号已切换")
        }
    }

    // Resolve one verified snapshot per round. Do not decrypt the same session for each
    // concurrent endpoint. Older manual sessions may still use the default WebView profile.
    private val cookies by lazy {
        checkSession()
        candidate ?: session.importedStudy?.let { openSession(it, owner) } ?: run {
            if (!session.studyLinked) throw StudySignInRequired()
            capture(defaultCookiesOrNull() ?: throw StudyBrowserUnsupported())
        }
    }

    override suspend fun courses(): Map<String, String> = query { adapter.courses() }
    override suspend fun assignments(): List<StudyAssignment> = query { adapter.assignments() }
    override suspend fun exams(courses: Map<String, String>): List<StudyExam> = query { adapter.exams(courses) }

    private suspend fun <T> query(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        checkSession()
        try {
            block()
        } finally {
            // Parsing a large response can overlap a sign-out or a different account's login.
            checkSession()
        }
    }

    private suspend fun read(endpoint: StudyEndpoint): StudyPage {
        val context = currentCoroutineContext()
        val start = endpoint.address.toHttpUrl()
        var url = start
        repeat(5) {
            context.ensureActive()
            context[StudyReadPermit]?.check()
            checkSession()
            if (StudyEndpoint.isLoginHost(url.host)) throw StudySignInRequired()
            if (url.host !in READ_HOSTS || !sameStudyEndpoint(start, url)) throw StudyPageChangedException()
            val cookie = cookies.getOrNull(sessionSlots.indexOf(endpoint))?.takeIf(String::isNotBlank)
                ?: throw StudySignInRequired()
            checkSession()
            val request = Request.Builder().url(url)
                .header("User-Agent", USER_AGENT)
                .header("Referer", PORTAL)
                .header("Cookie", cookie)
                .get()
                .build()
            context[StudyReadPermit]?.check()
            val page = http.newCall(request).consumeCancellable { response ->
                context.ensureActive()
                context[StudyReadPermit]?.check()
                checkSession()
                if (response.isRedirect) {
                    val location = response.header("Location") ?: throw StudyPageChangedException()
                    url = url.resolve(location) ?: throw StudyPageChangedException()
                    return@consumeCancellable null
                }
                if (response.code == 401) throw StudySignInRequired()
                if (!response.isSuccessful) throw IOException()
                val body = response.body ?: throw StudyPageChangedException()
                if (body.source().request(MAX_RESPONSE_BYTES + 1)) throw StudyPageChangedException()
                val text = body.string()
                context.ensureActive()
                checkSession()
                StudyPage(text, response.headers.getDate("Date")?.toInstant() ?: Instant.now())
            }
            if (page != null) return page
        }
        throw StudyPageChangedException()
    }

    companion object {
        const val PORTAL = StudyEndpoint.PORTAL
        private val http = OkHttpClient.Builder()
            .followRedirects(false)
            .callTimeout(18, TimeUnit.SECONDS)
            .build()
        private val deviceCipher = DeviceCipher("sdjupocket_study_session_v1")

        fun capture(manager: CookieManager): List<String> =
            captureStudyCookies(manager::getCookie)

        fun sealSession(values: List<String>, owner: String): String {
            require(values.size == sessionSlots.size)
            return deviceCipher.seal(values.joinToString("\n"), owner)
        }

        private fun openSession(blob: String, owner: String): List<String> = try {
            deviceCipher.open(blob, owner).split('\n').also { require(it.size == sessionSlots.size) }
        } catch (_: Exception) {
            throw StudySignInRequired()
        }

        // The host accepts only the origins it uses for the existing session slots.
        private val READ_HOSTS = setOf("mooc1-api.chaoxing.com", "mooc1.chaoxing.com")
        private const val MAX_RESPONSE_BYTES = 4L * 1024 * 1024
    }
}

/** Query parameters can change in a redirect. A different origin or path must never inherit a cookie. */
internal fun sameStudyEndpoint(endpoint: HttpUrl, target: HttpUrl) =
    endpoint.isHttps && target.isHttps && endpoint.port == 443 && target.port == 443 &&
        target.username.isEmpty() && target.password.isEmpty() &&
        endpoint.host == target.host && endpoint.encodedPath == target.encodedPath
