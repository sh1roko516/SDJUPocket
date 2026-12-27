package com.sh1roko.sdjupocket.data.remote

import com.sh1roko.sdjupocket.data.remote.atrust.ManualCookieStore
import com.sh1roko.sdjupocket.data.remote.atrust.ManualCookieInterceptor
import com.sh1roko.sdjupocket.data.remote.mportal.PersistentCookieJar
import com.sh1roko.sdjupocket.data.remote.notices.authenticatedNotices
import com.sh1roko.sdjupocket.data.remote.notices.publicNotices
import okhttp3.CookieJar
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.*
import org.junit.Test

class HttpProfileTest {
    @Test fun manualCookiesRespectDestinationAfterRedirectPolicy() {
        val store = ManualCookieStore(null)
        val generation = store.currentGeneration()
        val card = "card.sdju.edu.cn"
        val gate = "atrust.sdju.edu.cn"
        store.save(gate, listOf("sid=a", "sdp=b; Domain=.$card"), generation)
        store.save(card, listOf("sid=bad; Domain=$gate", "extra=bad; Domain=other.test"), generation)
        val injector = ManualCookieInterceptor(store)
        val start = Request.Builder().url("https://$gate/").header("Cookie", "unexpected").build()
        fun cookie(url: String): String? {
            val target = campusPolicy.prepare(start, start.newBuilder().url(url).build())
            return injector.prepare(target, generation).header("Cookie")
        }
        assertEquals("sid=a", cookie("https://$gate/"))
        assertEquals("sdp=b", cookie("https://$card/"))
        assertNull(cookie("https://$card:8443/"))
        assertNull(cookie("http://$card/"))
        assertNull(store.cookieHeader("other.test"))
        store.clear()
        assertThrows(java.io.IOException::class.java) { cookie("https://$card/") }
    }

    @Test fun sessionsDoNotInheritInterceptors() {
        val jar = PersistentCookieJar()
        val portal = buildHttpClient(jar)
        val payment = buildATrustClient(ManualCookieStore(null))
        val public = publicNotices()
        val private = authenticatedNotices(public)
        assertSame(jar, portal.cookieJar)
        assertTrue(portal.followRedirects && payment.followRedirects)
        assertEquals(30000, portal.callTimeoutMillis)
        assertEquals(1, portal.interceptors.size)
        assertTrue(payment.interceptors.isEmpty())
        assertSame(CookieJar.NO_COOKIES, payment.cookieJar)
        assertTrue(public.networkInterceptors.isEmpty())
        assertTrue(private.networkInterceptors.isNotEmpty())
        assertFalse(public.followRedirects || private.followRedirects)
        assertEquals(20000, private.callTimeoutMillis)
    }

    @Test fun onlySameOriginKeepsCampusHeaders() {
        val start = Request.Builder().url("https://a.test/")
            .header("sw-authorization", "sample").header("loginUserToken", "sample")
            .header("X-Id-Token", "sample").header("x-csrf-token", "sample")
            .header("Cookie", "sid=sample").header("Accept", "text/html").build()
        assertSame(start, campusPolicy.prepare(start, start))
        for (url in listOf("https://b.test/", "https://a.test:8443/", "http://a.test/")) {
            val hop = start.newBuilder().url(url).build()
            assertEquals(setOf("Accept"), campusPolicy.prepare(start, hop).headers.names())
            assertThrows(java.io.IOException::class.java) {
                campusPolicy.prepare(start, hop.newBuilder().post("body".toRequestBody()).build())
            }
        }
    }
}
