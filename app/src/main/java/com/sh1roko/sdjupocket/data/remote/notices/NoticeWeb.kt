package com.sh1roko.sdjupocket.data.remote.notices

import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import com.sh1roko.sdjupocket.contracts.notice.NoticeError
import com.sh1roko.sdjupocket.contracts.notice.NoticeList
import com.sh1roko.sdjupocket.core.network.BoundedTransport
import com.sh1roko.sdjupocket.core.network.interceptor
import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.remote.atrust.ATrustClient
import com.sh1roko.sdjupocket.data.remote.atrust.ManualCookieInterceptor
import com.sh1roko.sdjupocket.data.remote.atrust.ManualCookieStore
import com.sh1roko.sdjupocket.data.remote.campusPolicy
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

internal fun publicNotices() = OkHttpClient.Builder()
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
    private val credentials: CredentialStore,
    private val generation: Long,
    allowCampus: Boolean,
    private val checkModule: () -> Unit = {},
    private val publish: (() -> Unit) -> Unit = { it() },
) {
    val owner = session.loginName
    private val public = publicNotices()
    private val privateHttp = authenticatedNotices(public)
    private val cas = CasClient(privateHttp)
    private val gateway = ATrustClient(privateHttp.newBuilder().followRedirects(true).build(), privateHttp, cas)
    private val requests = NoticeRequests(
        guest = BoundedTransport(public),
        allowCampus = allowCampus,
        campus = BoundedTransport(privateHttp),
        checkOwner = ::checkOwner,
        renew = {
            val (user, password) = account()
            gateway.login(user, password)
        },
        ticket = { service ->
            val (user, password) = account()
            cas.login(user, password, service.toString()).ticket
        },
    )

    fun commit(write: () -> Unit) = session.accounts.commit(generation) {
        publish {
            checkOwner()
            write()
        }
    }

    fun checkOwner() {
        checkModule()
        if (owner.isBlank() || session.loginName != owner || session.generation != generation) {
            throw CancellationException("校园账号已变更")
        }
    }

    // Read the credentials under the same gate used to publish a new login. Network I/O stays outside it.
    private fun account(): Pair<String, String> = session.accounts.commit(generation) {
        checkOwner()
        credentials.load()?.takeIf { it.first == session.username }
            ?: throw NoticeError("请重新登录校园账号后查看校内通知")
    }

    suspend fun get(link: String, limit: Int = 4 * 1024 * 1024): Page = withContext(Dispatchers.IO) {
        requests.get(link, limit)
    }

    suspend fun campus(index: Int): NoticeList {
        val config = get(NoticeCategory.Campus.url)
        val endpoint = NoticeParser.campusEndpoint(config, index)
        return NoticeParser.campus(get(endpoint).html(), index)
    }
}
