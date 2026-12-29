package com.sh1roko.sdjupocket.adapters.chaoxing

import com.sh1roko.sdjupocket.contracts.study.StudyAssignment
import com.sh1roko.sdjupocket.contracts.study.StudyExam
import com.sh1roko.sdjupocket.contracts.study.StudyPageChangedException
import com.sh1roko.sdjupocket.contracts.study.StudyRequests
import com.sh1roko.sdjupocket.contracts.study.StudySignInRequired
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrl

/** No arbitrary URL or parameters can be supplied to the host's authenticated reader. */
enum class StudyEndpoint(val address: String) {
    HOMEWORK("https://mooc1-api.chaoxing.com/work/stu-work"),
    COURSES("https://mooc1-api.chaoxing.com/mycourse/backclazzdata?view=json&mcode="),
    EXAMS("https://mooc1.chaoxing.com/exam-ans/exam/test/examcode/examlist?edition=1&nohead=0&fid="),
    MOBILE_EXAMS("https://mooc1-api.chaoxing.com/exam-ans/exam/phone/examcode");

    internal val url = address.toHttpUrl()

    companion object {
        const val PORTAL = "https://i.mooc.chaoxing.com/space/index"
        private val loginHosts = setOf("passport.chaoxing.com", "passport2.chaoxing.com", "sso.chaoxing.com")

        fun isLoginHost(host: String) = host in loginHosts
    }
}

/** Only page content and server time cross the boundary. Never retain headers or redirected URLs. */
class StudyPage(val body: String, val date: Instant)

/** The host schedules the entire operation off the main thread, including parsing. */
class ChaoxingStudyRequests(private val read: suspend (StudyEndpoint) -> StudyPage) : StudyRequests {
    override suspend fun courses(): Map<String, String> =
        query(StudyEndpoint.COURSES) { StudyWebParser.courses(it.body) }

    override suspend fun assignments(): List<StudyAssignment> =
        query(StudyEndpoint.HOMEWORK) { StudyWebParser.assignments(it.body, StudyEndpoint.HOMEWORK.url, it.date) }

    override suspend fun exams(courses: Map<String, String>): List<StudyExam> {
        suspend fun load(endpoint: StudyEndpoint) = query(endpoint) {
            StudyWebParser.exams(it.body, endpoint.url, courses)
        }
        return try {
            load(StudyEndpoint.EXAMS)
        } catch (_: StudyPageChangedException) {
            load(StudyEndpoint.MOBILE_EXAMS)
        } catch (_: StudySignInRequired) {
            load(StudyEndpoint.MOBILE_EXAMS)
        }
    }

    private suspend fun <T> query(endpoint: StudyEndpoint, parse: (StudyPage) -> T): T {
        val context = currentCoroutineContext()
        context.ensureActive()
        val page = read(endpoint)
        context.ensureActive()
        if (page.body.contains("<title>用户登录</title>")) throw StudySignInRequired()
        val result = parse(page)
        context.ensureActive()
        return result
    }

    companion object {
        val timeZone: ZoneId = ZoneId.of("Asia/Shanghai")
    }
}
