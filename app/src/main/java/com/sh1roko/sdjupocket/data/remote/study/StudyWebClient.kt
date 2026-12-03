package com.sh1roko.sdjupocket.data.remote.study

import android.webkit.CookieManager
import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

internal class StudySignInRequired : IOException()

/** Read-only requests using the session established by the official login page. */
internal class StudyWebClient {
    private val http = OkHttpClient.Builder()
        .followRedirects(false)
        .callTimeout(18, TimeUnit.SECONDS)
        .build()

    suspend fun courses(): Map<String, String> {
        val page = read(COURSES)
        val json = runCatching { JSONObject(page.body) }.getOrNull() ?: throw StudyPageChangedException()
        if (json.optString("msg") == "请重新登录" || json.optString("errorMsg") == "请重新登录") {
            throw StudySignInRequired()
        }
        val channels = json.optJSONArray("channelList") ?: throw StudyPageChangedException()
        return buildMap {
            for (index in 0 until channels.length()) {
                val course = channels.optJSONObject(index)?.optJSONObject("content")
                    ?.optJSONObject("course")?.optJSONArray("data")?.optJSONObject(0) ?: continue
                val id = course.optString("id").trim()
                val name = course.optString("name").trim()
                if (id.isNotBlank() && name.isNotBlank()) put(id, name)
            }
        }
    }

    suspend fun assignments(): List<StudyAssignment> {
        val page = read(HOMEWORK)
        return StudyWebParser.assignments(page.body, page.url, page.date)
    }

    suspend fun exams(courses: Map<String, String>): List<StudyExam> = try {
        readExams(EXAMS, courses)
    } catch (_: StudyPageChangedException) {
        readExams(MOBILE_EXAMS, courses)
    } catch (_: StudySignInRequired) {
        readExams(MOBILE_EXAMS, courses)
    }

    private suspend fun readExams(url: HttpUrl, courses: Map<String, String>): List<StudyExam> {
        val page = read(url)
        return StudyWebParser.exams(page.body, page.url, courses)
    }

    private suspend fun read(startUrl: HttpUrl): Page = withContext(Dispatchers.IO) {
        var url = startUrl
        repeat(5) {
            ensureActive()
            if (url.host in LOGIN_HOSTS) throw StudySignInRequired()
            if (!url.isHttps || url.port != 443 || url.host !in READ_HOSTS) throw StudyPageChangedException()
            val cookie = CookieManager.getInstance().getCookie(url.toString())
                ?.takeIf(String::isNotBlank) ?: throw StudySignInRequired()
            val request = Request.Builder().url(url)
                .header("User-Agent", USER_AGENT)
                .header("Referer", PORTAL)
                .header("Cookie", cookie)
                .get()
                .build()
            http.newCall(request).execute().use { response ->
                ensureActive()
                if (response.isRedirect) {
                    val location = response.header("Location") ?: throw StudyPageChangedException()
                    url = url.resolve(location) ?: throw StudyPageChangedException()
                    return@repeat
                }
                if (response.code == 401) throw StudySignInRequired()
                if (!response.isSuccessful) throw IOException()
                val body = response.body ?: throw StudyPageChangedException()
                if (body.source().request(MAX_RESPONSE_BYTES + 1)) throw StudyPageChangedException()
                val text = body.string()
                if (text.contains("<title>用户登录</title>")) throw StudySignInRequired()
                return@withContext Page(url, text, response.headers.getDate("Date")?.toInstant() ?: Instant.now())
            }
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
        private val READ_HOSTS = setOf("mooc1-api.chaoxing.com", "mooc1.chaoxing.com", "mooc1-2.chaoxing.com", "mooc2-ans.chaoxing.com")
        private val LOGIN_HOSTS = setOf("passport.chaoxing.com", "passport2.chaoxing.com", "sso.chaoxing.com")
        private const val MAX_RESPONSE_BYTES = 4L * 1024 * 1024
    }
}
