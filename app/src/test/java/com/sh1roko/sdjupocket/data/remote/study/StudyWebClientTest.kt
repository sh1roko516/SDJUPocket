package com.sh1roko.sdjupocket.data.remote.study

import com.sh1roko.sdjupocket.adapters.chaoxing.StudyEndpoint
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudyWebClientTest {
    @Test fun redirectsMayChangeOnlyQueryAndFragmentForTheSameStudyCookie() {
        val baseUrl = StudyEndpoint.HOMEWORK.address.toHttpUrl()
        assertTrue(sameStudyEndpoint(baseUrl, baseUrl.resolve("?page=1#start")!!))
        for (target in listOf(
            "/work/next", "https://mooc1.chaoxing.com/work/stu-work", "http://mooc1-api.chaoxing.com/work/stu-work",
            "https://user@mooc1-api.chaoxing.com/work/stu-work", "https://mooc1-api.chaoxing.com:8080/work/stu-work",
        )) assertFalse(sameStudyEndpoint(baseUrl, baseUrl.resolve(target)!!))
    }

    @Test fun existingSessionSlotsRetainTheirOrderEvenWhenAnEndpointHasNoCookie() {
        val values = captureStudyCookies { url ->
            when (url) {
                "https://mooc1-api.chaoxing.com/work/stu-work" -> "work"
                "https://mooc1-api.chaoxing.com/mycourse/backclazzdata?view=json&mcode=" -> null
                "https://mooc1.chaoxing.com/exam-ans/exam/test/examcode/examlist?edition=1&nohead=0&fid=" -> "exam"
                "https://mooc1-api.chaoxing.com/exam-ans/exam/phone/examcode" -> "mobile"
                else -> error("Unexpected session endpoint")
            }
        }
        assertEquals(listOf("work", "", "exam", "mobile"), values)
    }
}
