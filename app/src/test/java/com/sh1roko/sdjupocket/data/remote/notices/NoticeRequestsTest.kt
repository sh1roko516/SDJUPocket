package com.sh1roko.sdjupocket.data.remote.notices

import com.sh1roko.sdjupocket.adapters.sdju.notice.SdjuNoticePage
import com.sh1roko.sdjupocket.adapters.sdju.notice.SdjuNoticeSession
import com.sh1roko.sdjupocket.adapters.sdju.notice.SdjuPublicNotices
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import com.sh1roko.sdjupocket.contracts.notice.NoticeError
import com.sh1roko.sdjupocket.contracts.notice.NoticeResource
import com.sh1roko.sdjupocket.contracts.notice.NoticeResourceKind
import com.sh1roko.sdjupocket.core.network.NetworkAccessDenied
import com.sh1roko.sdjupocket.core.network.Reply
import com.sh1roko.sdjupocket.core.network.ResponseTooLarge
import com.sh1roko.sdjupocket.core.network.Transport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeRequestsTest {
    private val publicLink = "https://$PUBLIC/news/1"
    private val privateLink = "https://$HALL/news/2"
    private val gateway = "https://atrust.sdju.edu.cn/portal/shortcut.html"
    private fun sso(service: String) = "https://authserver.sdju.edu.cn/login".toHttpUrl().newBuilder()
        .addQueryParameter("service", service).build().toString()
    private fun redirect(url: String) = Reply(302, headersOf("Location", url), byteArrayOf(), true)
    private fun success() = Reply(200, headersOf("Content-Type", "text/html"), "ok".toByteArray(), false)

    private fun requests(
        guest: Transport = Transport { _, _ -> error("unexpected public request") },
        campus: Transport = Transport { _, _ -> error("unexpected authenticated request") },
        checkOwner: () -> Unit = {},
        renew: suspend () -> Unit = { error("unexpected gateway login") },
        ticket: suspend (HttpUrl) -> String = { error("unexpected ticket") },
    ) = NoticeRequests(guest, campus, checkOwner, renew, ticket)

    @Test fun hostSeparatesPublicProtectedAndLoginOrigins() {
        fun check(url: String, notice: Boolean, authenticated: Boolean) {
            assertEquals(url, notice, url.toHttpUrl().isNoticeUrl())
            assertEquals(url, authenticated, url.toHttpUrl().isAuthenticatedNoticeOrigin())
        }
        check("https://www.sdju.edu.cn/", notice = true, authenticated = false)
        for (host in listOf("ehall.sdju.edu.cn", "mnews.sdju.edu.cn")) {
            check("https://$host/", notice = true, authenticated = true)
        }
        for (host in listOf("atrust.sdju.edu.cn", "authserver.sdju.edu.cn")) {
            check("https://$host/", notice = false, authenticated = true)
        }
        for (url in listOf(
            "https://other.sdju.edu.cn/", "https://mnews.sdju.edu.cn.example.org/",
            "https://user@ehall.sdju.edu.cn/", "http://mnews.sdju.edu.cn/", "https://atrust.sdju.edu.cn:444/",
        )) check(url, notice = false, authenticated = false)
    }

    @Test fun sdjuAdapterPagesPublicHeadlinesWithoutEnteringCampusLogin() = runBlocking {
        val first = "https://www.sdju.edu.cn/xwgg/list.htm"
        val second = "https://www.sdju.edu.cn/xwgg/list2.htm"
        val week = "https://www.sdju.edu.cn/yzap/list.htm"
        val calls = mutableListOf<String>()
        val chain = requests(guest = Transport { request, _ ->
            val url = request.url.toString()
            calls += url
            if (url == week) return@Transport redirect(sso(privateLink))
            val number = if (url == first) 1 else 2
            val html = """
                <div class="col_news_list">
                  <ul class="news_list"><li class="news">
                    <div class="news_title"><a href="/article/$number.htm">示例公告$number</a></div>
                  </li></ul>
                  <div class="wp_paging"><a class="next" href="list2.htm">下一页</a></div>
                </div>
            """.trimIndent()
            Reply(200, headersOf("Content-Type", "text/html"), html.toByteArray(), false)
        })
        val source = SdjuPublicNotices(object : SdjuNoticeSession {
            override suspend fun page(address: String, publicOnly: Boolean): SdjuNoticePage {
                assertTrue(publicOnly)
                val page = chain.get(address, 4096, publicOnly)
                return SdjuNoticePage(page.url.toString(), page.html())
            }

            override fun resource(address: String, kind: NoticeResourceKind): NoticeResource =
                error("unexpected resource")
        })
        val start = source.list(NoticeCategory.School, null)
        assertEquals(second, start.next)
        val next = source.list(NoticeCategory.School, start.next)
        assertEquals("示例公告2", next.items.single().title)
        assertEquals("https://www.sdju.edu.cn/article/2.htm", next.items.single().url)
        assertNull(next.next)
        assertTrue(runCatching { source.list(NoticeCategory.Week, null) }.exceptionOrNull() is NoticeError)
        assertEquals(listOf(first, second, week), calls)
    }

    @Test fun networkDenialIsRecoverableWithoutRetryingOrRenewingCredentials() = runBlocking {
        var attempts = 0
        val denied = Transport { _, _ -> attempts++; throw NetworkAccessDenied() }
        val chain = requests(guest = denied, campus = denied)
        for (url in listOf(publicLink, privateLink)) {
            val error = runCatching { chain.get(url, 1024) }.exceptionOrNull()
            assertEquals("无法联网，请检查应用的网络权限", (error as NoticeError).reason)
        }
        assertEquals(2, attempts)
    }

    @Test fun permissionDenialDuringEitherLoginStepReleasesTheSessionAndKeepsTheSameHint() = runBlocking {
        for (target in listOf(gateway, sso(privateLink))) {
            var reads = 0
            var logins = 0
            val chain = requests(
                campus = Transport { _, _ -> if (++reads == 1) redirect(target) else success() },
                renew = { assertEquals(gateway, target); logins++; throw NetworkAccessDenied() },
                ticket = { assertEquals(sso(privateLink), target); logins++; throw NetworkAccessDenied() },
            )
            val error = runCatching { chain.get(privateLink, 100) }.exceptionOrNull()
            assertEquals("无法联网，请检查应用的网络权限", (error as? NoticeError)?.reason)
            assertEquals(1, logins)
            assertEquals(1, reads)
            assertEquals("ok", withTimeout(3000) { chain.get(privateLink, 100).html() })
        }
    }

    @Test fun loginRestartsOriginalUrlAndSendsTicketOnlyToValidatedService() = runBlocking {
        val steps = mutableListOf<String>()
        var renewed = false
        val chain = requests(
            guest = Transport { request, limit ->
                assertEquals(100, limit)
                steps.add(request.url.toString())
                redirect(if (renewed) sso(privateLink) else gateway)
            },
            campus = Transport { request, limit ->
                assertEquals(100, limit)
                steps.add(request.url.toString())
                success()
            },
            renew = { check(!renewed); renewed = true },
            ticket = { service -> assertEquals(privateLink, service.toString()); "test" },
        )
        val page = chain.get(publicLink, 100)
        assertEquals(listOf(publicLink, publicLink, "$privateLink?ticket=test"), steps)
        assertEquals("ok", page.html())
        assertEquals("text/html", page.type)
    }

    @Test fun publicListingCannotEnterCampusLoginEvenWhenTheAccountHasAccess() = runBlocking {
        for (target in listOf(privateLink, gateway, sso(privateLink))) {
            var calls = 0
            val chain = requests(guest = Transport { _, _ -> calls++; redirect(target) })
            val failure = runCatching { chain.get(publicLink, 100, publicOnly = true) }.exceptionOrNull()
            assertTrue(failure is NoticeError)
            assertEquals(1, calls)
        }
        val guest = requests(guest = Transport { _, _ -> success() })
        assertEquals("ok", guest.get(publicLink, 100, publicOnly = true).html())
    }

    @Test fun invalidRedirectsCannotTriggerLoginOrForwardCredentials() = runBlocking {
        for (target in listOf(
            "https://other.test/", "http://$HALL/news", "https://$HALL:444/news", "https://user@$HALL/news",
            "http://atrust.sdju.edu.cn/portal/shortcut.html", sso(publicLink), sso("https://other.test/"),
        )) {
            var calls = 0
            val chain = requests(guest = Transport { _, _ -> calls++; redirect(target) })
            assertTrue(runCatching { chain.get(publicLink, 100) }.exceptionOrNull() is NoticeError)
            assertEquals(1, calls)
        }
    }

    @Test fun resourceAndRedirectLimitsSurviveEnteringAuthenticatedScope() = runBlocking {
        var calls = 0
        val chain = requests(
            guest = Transport { _, _ -> calls++; redirect(privateLink) },
            campus = Transport { _, _ -> calls++; redirect(publicLink) },
        )
        assertTrue(runCatching { chain.get(publicLink, 8) }.exceptionOrNull() is NoticeError)
        assertEquals(14, calls)
        val large = requests(campus = Transport { _, _ -> throw ResponseTooLarge() })
        val error = runCatching { large.get(privateLink, 8) }.exceptionOrNull()
        assertEquals("文件较大，请打开原网页查看", (error as NoticeError).reason)
    }

    @Test fun publicResourcesRunInParallelButRedirectedPrivateRequestsSerialize() = runBlocking {
        val release = CompletableDeferred<Unit>()
        var publicCalls = 0
        var privateCalls = 0
        val chain = requests(
            guest = Transport { _, _ -> publicCalls++; redirect(privateLink) },
            campus = Transport { _, _ -> privateCalls++; release.await(); success() },
        )
        val first = async(start = CoroutineStart.UNDISPATCHED) { chain.get(publicLink, 10) }
        val second = async(start = CoroutineStart.UNDISPATCHED) { chain.get(publicLink, 10) }
        assertEquals(2, publicCalls)
        assertEquals(1, privateCalls)
        assertFalse(second.isCompleted)
        release.complete(Unit)
        withTimeout(3000) { first.await(); second.await() }
        assertEquals(2, privateCalls)
    }

    @Test fun accountChangeRejectsPendingResponseAndQueuedRenewal() = runBlocking {
        val release = CompletableDeferred<Unit>()
        var generation = 1
        var renewed = false
        val chain = requests(
            guest = Transport { _, _ -> redirect(gateway) },
            campus = Transport { _, _ -> release.await(); success() },
            checkOwner = { if (generation != 1) throw CancellationException("account changed") },
            renew = { renewed = true },
        )
        val first = async(start = CoroutineStart.UNDISPATCHED) { chain.get(privateLink, 10) }
        val second = async(start = CoroutineStart.UNDISPATCHED) { chain.get(publicLink, 10) }
        generation++
        release.complete(Unit)
        withTimeout(3000) { first.join(); second.join() }
        assertTrue(first.isCancelled && second.isCancelled)
        assertFalse(renewed)
    }

    @Test fun cancelledOwnerReleasesPrivateLock() = runBlocking {
        var calls = 0
        val chain = requests(campus = Transport { _, _ ->
            if (++calls == 1) awaitCancellation()
            success()
        })
        val first = async(start = CoroutineStart.UNDISPATCHED) { chain.get(privateLink, 10) }
        first.cancelAndJoin()
        assertEquals("ok", withTimeout(3000) { chain.get(privateLink, 10).html() })
    }

    @Test fun publicOnlyAssemblyCannotStartAuthenticationViaRedirects() = runBlocking {
        for (url in listOf(privateLink, sso(privateLink), gateway)) {
            val chain = NoticeRequests(
                guest = Transport { _, _ -> redirect(url) },
                campus = Transport { _, _ -> error("private request") },
                checkOwner = {}, renew = { error("login") }, ticket = { error("ticket") },
                allowCampus = false,
            )
            assertTrue(runCatching { chain.get(publicLink, 100) }.exceptionOrNull() is NoticeError)
            assertTrue(runCatching { chain.get(privateLink, 100) }.exceptionOrNull() is NoticeError)
        }
    }
}
