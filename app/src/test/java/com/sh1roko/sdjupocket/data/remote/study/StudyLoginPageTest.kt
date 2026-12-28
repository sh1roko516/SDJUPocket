package com.sh1roko.sdjupocket.data.remote.study

import com.sh1roko.sdjupocket.data.remote.study.StudyLoginPage.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

class StudyLoginPageTest {
    @Test fun matchesOnlyTheOfficialFormAndKnownReturnPaths() {
        assertEquals(Kind.FORM, StudyLoginPage.identify(StudyLoginPage.URL))
        assertEquals(Kind.FORM, StudyLoginPage.identify("https://passport2.chaoxing.com:443/login?lang=zh#form"))
        assertEquals(Kind.PORTAL, StudyLoginPage.identify(StudyWebClient.PORTAL))
        assertEquals(Kind.PORTAL, StudyLoginPage.identify("https://i.chaoxing.com/base?from=mobile"))
        for (url in listOf(
            "https://passport2.chaoxing.com/login/",
            "https://passport2.chaoxing.com/%6cogin",
            "https://passport.chaoxing.com/login",
            "https://i.mooc.chaoxing.com/space/index2",
            "https://i.chaoxing.com/other?redirect=/base",
        )) assertEquals(url, Kind.OTHER, StudyLoginPage.identify(url))
    }

    @Test fun rejectsUnexpectedOriginsBeforeLoginOrVerification() {
        for (url in listOf(
            null, "", "about:blank", "file:///login", "javascript:void(0)",
            "http://passport2.chaoxing.com/login",
            "https://passport2.chaoxing.com:444/login",
            "https://evilchaoxing.com/login",
            "https://i.chaoxing.com.example.org/base",
            "https://i.chaoxing.com@example.org/base",
            "https://example.org@passport2.chaoxing.com/login",
        )) assertEquals(url, Kind.BLOCKED, StudyLoginPage.identify(url))
    }
}
