package com.sh1roko.sdjupocket.data.remote.study

import android.webkit.CookieManager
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
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** Read-only requests using the session established by the official login page. */
internal class StudyWebClient(
    private val session: SessionStore,
    private val candidate: List<String>? = null,
    private val revision: Long = session.studyRevisions.value,
) : StudyRequests {
    private val owner = session.loginName
    private val generation = session.generation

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

    private fun cookieFor(endpoint: HttpUrl, url: HttpUrl): String {
        checkSession()
        if (!sameStudyEndpoint(endpoint, url)) throw StudyPageChangedException()
        val value = cookies.getOrNull(ENDPOINTS.indexOf(endpoint))
        checkSession()
        return value?.takeIf(String::isNotBlank) ?: throw StudySignInRequired()
    }

    override suspend fun courses(): Map<String, String> = withContext(Dispatchers.IO) {
        val page = read(COURSES)
        val json = runCatching { JSONObject(page.body) }.getOrNull() ?: throw StudyPageChangedException()
        if (json.optString("msg") == "请重新登录" || json.optString("errorMsg") == "请重新登录") {
            throw StudySignInRequired()
        }
        val channels = json.optJSONArray("channelList") ?: throw StudyPageChangedException()
        buildMap {
            for (index in 0 until channels.length()) {
                val course = channels.optJSONObject(index)?.optJSONObject("content")
                    ?.optJSONObject("course")?.optJSONArray("data")?.optJSONObject(0) ?: continue
                val id = course.optString("id").trim()
                val name = course.optString("name").trim()
                if (!course.isNull("id") && !course.isNull("name") && id.isNotBlank() && name.isNotBlank()) put(id, name)
            }
        }
    }

    override suspend fun assignments(): List<StudyAssignment> = withContext(Dispatchers.IO) {
        val page = read(HOMEWORK)
        StudyWebParser.assignments(page.body, page.url, page.date)
    }

    override suspend fun exams(courses: Map<String, String>): List<StudyExam> = try {
        readExams(EXAMS, courses)
    } catch (_: StudyPageChangedException) {
        readExams(MOBILE_EXAMS, courses)
    } catch (_: StudySignInRequired) {
        readExams(MOBILE_EXAMS, courses)
    }

    private suspend fun readExams(url: HttpUrl, courses: Map<String, String>): List<StudyExam> = withContext(Dispatchers.IO) {
        val page = read(url)
        StudyWebParser.exams(page.body, page.url, courses)
    }

    private suspend fun read(startUrl: HttpUrl): Page = withContext(Dispatchers.IO) {
        var url = startUrl
        repeat(5) {
            ensureActive()
            if (url.host in LOGIN_HOSTS) throw StudySignInRequired()
            if (!url.isHttps || url.port != 443 || url.host !in READ_HOSTS) throw StudyPageChangedException()
            val cookie = cookieFor(startUrl, url)
            val request = Request.Builder().url(url)
                .header("User-Agent", USER_AGENT)
                .header("Referer", PORTAL)
                .header("Cookie", cookie)
                .get()
                .build()
            val page = http.newCall(request).consumeCancellable { response ->
                ensureActive()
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
                if (text.contains("<title>用户登录</title>")) throw StudySignInRequired()
                Page(url, text, response.headers.getDate("Date")?.toInstant() ?: Instant.now())
            }
            if (page != null) return@withContext page
        }
        throw StudyPageChangedException()
    }

    private data class Page(val url: HttpUrl, val body: String, val date: Instant)

    companion object {
        const val PORTAL = "https://i.mooc.chaoxing.com/space/index"
        private val HOMEWORK = "https://mooc1-api.chaoxing.com/work/stu-work".toHttpUrl()
        private val EXAMS = "https://mooc1.chaoxing.com/exam-ans/exam/test/examcode/examlist?edition=1&nohead=0&fid=".toHttpUrl()
        private val MOBILE_EXAMS = "https://mooc1-api.chaoxing.com/exam-ans/exam/phone/examcode".toHttpUrl()
        private val COURSES = "https://mooc1-api.chaoxing.com/mycourse/backclazzdata?view=json&mcode=".toHttpUrl()
        // Ordered by backup format v1. Retain compatibility with locally stored sessions.
        private val ENDPOINTS = listOf(HOMEWORK, COURSES, EXAMS, MOBILE_EXAMS)
        private val http = OkHttpClient.Builder()
            .followRedirects(false)
            .callTimeout(18, TimeUnit.SECONDS)
            .build()
        private val deviceCipher = DeviceCipher("sdjupocket_study_session_v1")

        fun capture(manager: CookieManager): List<String> =
            ENDPOINTS.map { manager.getCookie(it.toString()).orEmpty() }

        fun sealSession(values: List<String>, owner: String): String {
            require(values.size == ENDPOINTS.size)
            return deviceCipher.seal(values.joinToString("\n"), owner)
        }

        private fun openSession(blob: String, owner: String): List<String> = try {
            deviceCipher.open(blob, owner).split('\n').also { require(it.size == ENDPOINTS.size) }
        } catch (_: Exception) {
            throw StudySignInRequired()
        }

        private val READ_HOSTS = setOf("mooc1-api.chaoxing.com", "mooc1.chaoxing.com", "mooc1-2.chaoxing.com", "mooc2-ans.chaoxing.com")
        private val LOGIN_HOSTS = setOf("passport.chaoxing.com", "passport2.chaoxing.com", "sso.chaoxing.com")
        private const val MAX_RESPONSE_BYTES = 4L * 1024 * 1024
    }
}

/** Query parameters can change in a redirect. A different origin or path must never inherit a cookie. */
internal fun sameStudyEndpoint(endpoint: HttpUrl, target: HttpUrl) =
    endpoint.isHttps && target.isHttps && endpoint.port == 443 && target.port == 443 &&
        target.username.isEmpty() && target.password.isEmpty() &&
        endpoint.host == target.host && endpoint.encodedPath == target.encodedPath
