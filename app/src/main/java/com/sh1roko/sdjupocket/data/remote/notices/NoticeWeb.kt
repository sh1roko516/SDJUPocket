package com.sh1roko.sdjupocket.data.remote.notices

import com.sh1roko.sdjupocket.adapters.sdju.notice.SdjuNoticeDirectory
import com.sh1roko.sdjupocket.adapters.sdju.notice.SdjuNoticePage
import com.sh1roko.sdjupocket.adapters.sdju.notice.SdjuNoticeSession
import com.sh1roko.sdjupocket.contracts.notice.NoticeError
import com.sh1roko.sdjupocket.contracts.notice.NoticeResourceKind
import com.sh1roko.sdjupocket.core.network.BoundedTransport
import com.sh1roko.sdjupocket.core.network.Transport
import com.sh1roko.sdjupocket.core.network.handleNetworkDenial
import com.sh1roko.sdjupocket.core.network.interceptor
import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.remote.atrust.ATrustClient
import com.sh1roko.sdjupocket.data.remote.atrust.ManualCookieInterceptor
import com.sh1roko.sdjupocket.data.remote.atrust.ManualCookieStore
import com.sh1roko.sdjupocket.data.remote.campusPolicy
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

internal fun publicNotices() = OkHttpClient.Builder().handleNetworkDenial()
    .followRedirects(false).callTimeout(20, TimeUnit.SECONDS).build()

internal fun authenticatedNotices(public: OkHttpClient) = public.newBuilder()
    .addNetworkInterceptor { chain ->
        if (!chain.request().url.isAuthenticatedNoticeOrigin()) {
            throw NoticeError("请在原网页查看此通知")
        }
        chain.proceed(chain.request())
    }
    .addNetworkInterceptor(campusPolicy.interceptor())
    .addNetworkInterceptor(ManualCookieInterceptor(ManualCookieStore(null)))
    .build()

/** A separate in-memory session per logged-in user. Never pass a portal cookie to the public site. */
internal class NoticeWeb(
    private val session: SessionStore,
    private val credentials: () -> CredentialStore,
    private val generation: Long,
    allowCampus: Boolean,
    private val checkOwner: () -> Unit,
) : SdjuNoticeSession {
    private val public by lazy { publicNotices() }
    private val privateHttp by lazy { authenticatedNotices(public) }
    private val protectedTransport by lazy { BoundedTransport(privateHttp) }
    private val cas by lazy { CasClient(privateHttp) }
    private val gateway by lazy {
        ATrustClient(privateHttp.newBuilder().followRedirects(true).build(), privateHttp, cas)
    }
    private val requests by lazy {
        NoticeRequests(
            guest = BoundedTransport(public),
            allowCampus = allowCampus,
            campus = Transport { request, limit -> protectedTransport.fetch(request, limit) },
            checkOwner = checkOwner,
            renew = {
                val (user, password) = account()
                gateway.login(user, password)
            },
            ticket = { service ->
                val (user, password) = account()
                cas.login(user, password, service.toString()).ticket
            },
        )
    }
    private val resources = NoticeResources({ url, limit -> requests.get(url, limit) }, checkOwner)

    // Read the credentials under the same gate used to publish a new login. Network I/O stays outside it.
    private fun account(): Pair<String, String> = session.accounts.commit(generation) {
        checkOwner()
        credentials().load()?.takeIf { it.first == session.username }
            ?: throw NoticeError("请重新登录校园账号后查看校内通知")
    }

    override suspend fun page(address: String, publicOnly: Boolean) = withContext(Dispatchers.IO) {
        checkOwner()
        if (!SdjuNoticeDirectory.acceptsHeadline(address)) throw NoticeError("该通知地址已失效")
        val response = requests.get(address, 4 * 1024 * 1024, publicOnly)
        // Do not pass the last redirect's ticket (or any other query parameters) into the parser.
        val base = response.url.newBuilder().query(null).fragment(null).build()
        SdjuNoticePage(base.toString(), response.html()).also { checkOwner() }
    }

    override fun resource(address: String, kind: NoticeResourceKind) = resources.bind(address, kind)
}
