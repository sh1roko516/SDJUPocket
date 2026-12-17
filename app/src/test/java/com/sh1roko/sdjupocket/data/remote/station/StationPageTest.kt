package com.sh1roko.sdjupocket.data.remote.station

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StationPageTest {
    @Test
    fun documentsAreBoundToTheirOwnPathAndTrustedOrigin() {
        for (page in StationPage.entries) {
            assertTrue(page.matches(page.url))
            assertTrue(page.matches(page.url.replace("pages-fast.", "pages.") + "#result"))
            assertTrue(page.matches("https://pages.m.taobao.com${page.path}?from=mobile"))
            for (other in StationPage.entries - page) assertFalse(page.matches(other.url))
            for (prefix in listOf(
                "http://pages-fast.m.taobao.com", "https://pages-fast.m.taobao.com.example.org",
                "https://user@pages.m.taobao.com", "https://pages.m.taobao.com@evil.test",
                "https://pages.m.taobao.com:8443", "file://pages.m.taobao.com", "javascript:",
            )) assertFalse(page.matches(prefix + page.path))
            assertFalse(page.matches(page.url.substringBefore('?') + "/../login"))
        }
    }

    @Test
    fun addMaySwitchToTheClientRenderedSearchDocument() {
        val clientPage = StationPage.Add.url.replace("school-search-ssr", "school-search")
        assertTrue(StationPage.Add.matches(clientPage))
        assertFalse(StationPage.Add.matches(clientPage.replace("school-search", "school-search-other")))
        assertFalse(StationPage.Pending.matches(clientPage))
    }

    @Test
    fun signInAndDeliveryDocumentsAreSeparate() {
        val auth = "https://login.m.taobao.com/login.htm?redirectURL=return"
        assertTrue(StationPage.isAuth(auth))
        assertFalse(StationPage.Identity.matches(auth))
        assertFalse(StationPage.isAuth(StationPage.Identity.url))
        assertFalse(StationPage.isAuth("https://login.m.taobao.com.example.org/login.htm"))
        assertFalse(StationPage.isAuth("http://login.m.taobao.com/login.htm"))
        assertFalse(StationPage.isAuth("https://pages.m.taobao.com/article?foo=/login.htm"))
    }

    @Test
    fun acceptOneWaybillAndRejectFreeText() {
        for (valid in listOf("SF123456789", "1234567890", "YT-987654", "A".repeat(50))) {
            assertTrue(StationPage.validWaybill(valid))
        }
        for (invalid in listOf("", "12345", "A".repeat(51), "a123456\nb123456", "123456 987", "x';alert(1)")) {
            assertFalse(StationPage.validWaybill(invalid))
        }
    }
}
