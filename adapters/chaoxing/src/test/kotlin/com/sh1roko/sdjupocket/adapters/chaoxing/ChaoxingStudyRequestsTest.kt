package com.sh1roko.sdjupocket.adapters.chaoxing

import com.sh1roko.sdjupocket.contracts.study.StudyPageChangedException
import com.sh1roko.sdjupocket.contracts.study.StudySignInRequired
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ChaoxingStudyRequestsTest {
    private val now = Instant.parse("2026-12-31T14:00:00Z")

    @Test fun resolvesCourseNamesAndUsesServerTimeWithoutFollowingLinks() = runBlocking {
        val calls = mutableListOf<StudyEndpoint>()
        val requests = ChaoxingStudyRequests { endpoint ->
            calls.add(endpoint)
            val body = when (endpoint) {
                StudyEndpoint.COURSES -> """{"channelList":[{},null,
                    {"content":{"course":{"data":[{"id":42,"name":" 数学 "}]}}},
                    {"content":{"course":{"data":[{"id":"7","name":"物理"}]}}},
                    {"content":{"course":{"data":[{"id":null,"name":"无编号"}]}}}
                ]}"""
                StudyEndpoint.HOMEWORK -> """<ul class="nav"><li data="/task?courseId=42"><div role="option">
                    <p>小测</p><span>未提交</span><span>数…</span><span class="fr">还剩 30 分钟</span>
                    </div></li></ul>"""
                else -> error("Unexpected read")
            }
            StudyPage(body, now)
        }
        assertEquals(mapOf("42" to "数学", "7" to "物理"), requests.courses())
        val item = requests.assignments().single()
        assertEquals("42", item.courseId)
        assertEquals(now.plusSeconds(1800), item.deadline)
        assertEquals(listOf(StudyEndpoint.COURSES, StudyEndpoint.HOMEWORK), calls)
    }

    @Test fun distinguishesEmptyChannelsExpiredLoginsAndMalformedDocuments() {
        fun read(body: String) = runBlocking { ChaoxingStudyRequests { StudyPage(body, now) }.courses() }
        assertTrue(read("""{"channelList":[]}""").isEmpty())
        for (body in listOf("""{"msg":"请重新登录"}""", """{"errorMsg":"请重新登录"}""", "<title>用户登录</title>")) {
            assertThrows(StudySignInRequired::class.java) { read(body) }
        }
        for (body in listOf(
            "{}", """{"channelList":{}}""", """{"channelList":[],"channelList":[]}""",
            """{"channelList":[]}trailing""", """{"channelList":""" + "[".repeat(1000),
        )) assertThrows(StudyPageChangedException::class.java) { read(body) }
    }

    @Test fun retriesTheFixedMobilePageOnceForExpiredOrUnrecognizedDesktopExams() = runBlocking {
        for (desktop in listOf("<title>用户登录</title>", "<p>未知格式</p>")) {
            val calls = mutableListOf<StudyEndpoint>()
            val requests = ChaoxingStudyRequests { endpoint ->
                calls.add(endpoint)
                val body = when (endpoint) {
                    StudyEndpoint.EXAMS -> desktop
                    StudyEndpoint.MOBILE_EXAMS -> """<ul class="ks_list"><li data="/test?moocId=42">
                        <dl><dt>期末</dt><dd>上午</dd></dl><span class="ks_state">未开始</span></li></ul>"""
                    else -> error("Unexpected read")
                }
                StudyPage(body, now)
            }
            assertEquals("数学", requests.exams(mapOf("42" to "数学")).single().course)
            assertEquals(listOf(StudyEndpoint.EXAMS, StudyEndpoint.MOBILE_EXAMS), calls)
        }
    }

    @Test fun cancellationTransportErrorsAndExplicitEmptyListsNeverTriggerFallback() {
        for (failure in listOf(CancellationException(), IOException())) {
            val calls = mutableListOf<StudyEndpoint>()
            val requests = ChaoxingStudyRequests {
                calls.add(it)
                throw failure
            }
            assertThrows(failure.javaClass) { runBlocking { requests.exams(emptyMap()) } }
            assertEquals(listOf(StudyEndpoint.EXAMS), calls)
        }
        val requests = ChaoxingStudyRequests {
            assertEquals(StudyEndpoint.EXAMS, it)
            StudyPage("<p>暂无考试</p>", now)
        }
        assertTrue(runBlocking { requests.exams(emptyMap()) }.isEmpty())
    }
}
