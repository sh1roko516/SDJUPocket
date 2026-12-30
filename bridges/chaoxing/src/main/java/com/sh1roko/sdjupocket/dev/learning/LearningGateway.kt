package com.sh1roko.sdjupocket.dev.learning

import com.sh1roko.sdjupocket.dev.ChaoxingDeadline
import com.sh1roko.sdjupocket.adapters.chaoxing.ChaoxingStudyRequests
import com.sh1roko.sdjupocket.adapters.chaoxing.StudyEndpoint
import com.sh1roko.sdjupocket.adapters.chaoxing.StudyPage
import com.sh1roko.sdjupocket.contracts.study.StudyPageChangedException
import com.sh1roko.sdjupocket.contracts.study.StudySignInRequired
import com.sh1roko.sdjupocket.core.network.consumeCancellable
import com.sh1roko.sdjupocket.core.network.handleNetworkDenial
import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import com.sh1roko.sdjupocket.data.remote.study.StudyWebClient
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request

private val gateway by lazy { LearningGateway() }

internal suspend fun fetchLearning(cookies: List<String>): LearningData = gateway.fetch(cookies)

/** Only the fixed host endpoints can initiate requests. An offline interceptor cannot reach DNS. */
internal class LearningGateway(offline: Interceptor? = null) {
    private val http = OkHttpClient.Builder()
        .handleNetworkDenial()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .cookieJar(CookieJar.NO_COOKIES)
        .callTimeout(18, TimeUnit.SECONDS)
        .apply {
            if (offline != null) {
                addInterceptor(offline)
                addInterceptor { throw IOException() }
            }
        }
        .build()

    suspend fun fetch(cookies: List<String>): LearningData = withContext(Dispatchers.IO) {
        val session = Session(cookies.toList())
        val requests = ChaoxingStudyRequests { endpoint -> read(endpoint, session.cookie(endpoint)) }
        val courses = async {
            section {
                requests.courses().checkedCourses().also { names ->
                    names.forEach { (id, name) -> session.checkFields(id, name) }
                }
            }
        }
        val reminders = mutableListOf<ChaoxingDeadline>()
        val assignments = async {
            section {
                val rows = requests.assignments()
                val names = courses.await().value.orEmpty()
                rows.map { row ->
                    val id = row.courseId?.trim()?.takeIf(String::isNotEmpty)
                    val course = names[id] ?: row.course.trim()
                    session.checkFields(row.title, course, id.orEmpty())
                    row.chaoxingDeadline()?.let(reminders::add)
                    row.copy(title = row.title.trim(), course = course, courseId = id, reminderId = null)
                }.checkedAssignments()
            }
        }
        val names = courses.await()
        val exams = section {
            requests.exams(names.value.orEmpty()).map { row ->
                session.checkFields(row.title, row.course, row.time, row.status)
                row.copy(
                    title = row.title.trim(), course = row.course.trim(),
                    time = row.time.trim(), status = row.status.trim(),
                )
            }.checkedExams()
        }
        val homework = assignments.await()
        ensureActive()
        if (names.value == null && homework.value == null && exams.value == null) {
            if ("changed" in listOf(names.status, homework.status, exams.status)) throw StudyPageChangedException()
            throw IOException()
        }
        LearningData(System.currentTimeMillis(), names, homework, exams,
            if (homework.value != null) reminders else emptyList())
    }

    private suspend fun <T : Any> section(load: suspend () -> T): LearningSection<T> = try {
        currentCoroutineContext().ensureActive()
        val value = load()
        currentCoroutineContext().ensureActive()
        LearningSection("ok", value)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: StudySignInRequired) {
        // Never authorize a new session using a sibling's successful response after explicit expiry.
        throw StudySignInRequired()
    } catch (_: StudyPageChangedException) {
        LearningSection("changed", null)
    } catch (_: IOException) {
        currentCoroutineContext().ensureActive()
        LearningSection("unavailable", null)
    } catch (_: Exception) {
        // Parsing diagnostics can contain page text or URLs.
        currentCoroutineContext().ensureActive()
        LearningSection("changed", null)
    }

    private suspend fun read(endpoint: StudyEndpoint, cookie: String): StudyPage {
        val context = currentCoroutineContext()
        val start = endpoint.address.toHttpUrl()
        var url = start
        repeat(5) {
            context.ensureActive()
            if (StudyEndpoint.isLoginHost(url.host)) throw StudySignInRequired()
            if (!allowed(start, url)) throw StudyPageChangedException()
            val request = Request.Builder().url(url).get()
                .header("User-Agent", USER_AGENT)
                .header("Referer", StudyEndpoint.PORTAL)
                .header("Cache-Control", "no-store")
                .header("Cookie", cookie)
                .build()
            val page = http.newCall(request).consumeCancellable { response ->
                context.ensureActive()
                if (response.priorResponse != null || response.request.url != url || response.request.method != "GET") {
                    throw StudyPageChangedException()
                }
                if (response.isRedirect) {
                    val next = response.headers("Location").singleOrNull() ?: throw StudyPageChangedException()
                    url = url.resolve(next) ?: throw StudyPageChangedException()
                    return@consumeCancellable null
                }
                if (response.code == 401) throw StudySignInRequired()
                if (response.code != 200) throw IOException()
                val body = response.body ?: throw StudyPageChangedException()
                if (body.contentLength() > BODY_LIMIT || body.source().request(BODY_LIMIT + 1)) {
                    throw StudyPageChangedException()
                }
                val text = body.string()
                context.ensureActive()
                if ('\uFFFD' in text) throw StudyPageChangedException()
                StudyPage(text, response.headers.getDate("Date")?.toInstant() ?: Instant.now())
            }
            if (page != null) return page
        }
        throw StudyPageChangedException()
    }

    private fun allowed(start: HttpUrl, url: HttpUrl): Boolean =
        start.isHttps && url.isHttps && start.port == 443 && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty() && url.host in READ_HOSTS &&
            start.host == url.host && start.encodedPath == url.encodedPath

    private companion object {
        val READ_HOSTS = setOf("mooc1-api.chaoxing.com", "mooc1.chaoxing.com")
        const val BODY_LIMIT = 4L * 1024 * 1024
    }
}

/** Keep a single, immutable path-specific snapshot for the whole request round. */
private class Session(private val cookies: List<String>) {
    init {
        if (cookies.size != StudyWebClient.slots.size ||
            cookies.any { value -> value.length > 64 * 1024 || value.any { it !in ' '..'~' } }
        ) throw StudySignInRequired()
        cookie(StudyEndpoint.HOMEWORK)
        cookie(StudyEndpoint.COURSES)
        if (cookies[StudyWebClient.slots.indexOf(StudyEndpoint.EXAMS)].isBlank()) cookie(StudyEndpoint.MOBILE_EXAMS)
    }

    fun cookie(endpoint: StudyEndpoint): String =
        cookies[StudyWebClient.slots.indexOf(endpoint)].takeIf(String::isNotBlank) ?: throw StudySignInRequired()

    // Inspect only selected fields. A legitimate HTML page can refer to its user in unrelated links.
    private val privateText = cookies.flatMap { it.split(';') }.map(String::trim).filter(String::isNotEmpty)
        .flatMap { pair ->
            val value = pair.substringAfter('=', "")
            if (value.length >= 8) listOf(pair, value) else listOf(pair)
        }.toSet()

    fun checkFields(vararg fields: String) {
        if (fields.any { field -> privateText.any { it in field } }) throw StudyPageChangedException()
    }
}
