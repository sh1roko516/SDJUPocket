package com.sh1roko.sdjupocket.data.remote.seat

import com.sh1roko.sdjupocket.core.network.BoundedTransport
import com.sh1roko.sdjupocket.core.network.consumeCancellable
import com.sh1roko.sdjupocket.core.network.handleNetworkDenial
import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import com.sh1roko.sdjupocket.data.remote.seat.SeatClient.Companion.HOME
import com.sh1roko.sdjupocket.data.remote.seat.SeatClient.Companion.ORIGIN
import com.sh1roko.sdjupocket.data.remote.seat.SeatClient.Companion.service
import com.sh1roko.sdjupocket.data.remote.seat.SeatClient.Companion.trusted
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject

/** One in-memory reader session per account activation. A form gets a fresh CAS exchange. */
internal class SeatSession(
    private val session: SessionStore,
    private val credentials: CredentialStore,
    private val checkCurrent: () -> Unit,
) {
    private val owner = session.loginName
    private val generation = session.generation
    private val lock = Mutex()
    private var token = ""

    private companion object {
        // Only the cookie-free pool is shared. Each CAS exchange uses its own cookie jar.
        val http = OkHttpClient.Builder().handleNetworkDenial().followRedirects(false).retryOnConnectionFailure(false)
            .callTimeout(15, TimeUnit.SECONDS).build()
        val transport = BoundedTransport(http)
    }

    private fun checkOwner() {
        checkCurrent()
        if (owner.isBlank() || owner != session.loginName || generation != session.generation) {
            throw SeatError("校园账号已切换，请重新进入座位预约")
        }
    }

    suspend fun callback(): HttpUrl {
        currentCoroutineContext().ensureActive()
        checkOwner()
        val saved = credentials.load()?.takeIf { it.first == session.username }
            ?: throw SeatError("请先重新登录校园账号")
        val client = http.newBuilder().cookieJar(object : CookieJar {
            val jar = mutableListOf<Cookie>()
            override fun loadForRequest(url: HttpUrl) = jar.filter { it.matches(url) && it.expiresAt > System.currentTimeMillis() }
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                cookies.forEach { c ->
                    jar.removeAll { it.domain == c.domain && it.name == c.name && it.path == c.path }
                    jar.add(c)
                }
            }
        }).build()
        suspend fun get(url: HttpUrl): String? {
            checkOwner()
            return client.newCall(Request.Builder().url(url).build()).consumeCancellable { it.header("Location") }
        }
        get(service)
        checkOwner()
        currentCoroutineContext().ensureActive()
        val ticket = CasClient(client).loginCancellable(saved.first, saved.second, service.toString()).ticket
        var url = service.newBuilder().addQueryParameter("ticket", ticket).build()
        repeat(5) {
            checkOwner()
            currentCoroutineContext().ensureActive()
            url = get(url)?.let(url::resolve)?.takeIf { trusted(it) }
                ?: throw SeatError("学校认证未完成，请稍后重试")
            if (url.encodedPath == "/h5/index.html" && url.fragment?.startsWith("/cas") == true) {
                checkOwner()
                return url
            }
            if (url.encodedPath != service.encodedPath) throw SeatError("学校认证地址已变更")
        }
        throw SeatError("学校认证跳转次数过多")
    }

    private suspend fun post(path: String, params: JSONObject, auth: String = ""): JSONObject {
        currentCoroutineContext().ensureActive()
        checkOwner()
        val req = Request.Builder().url("$ORIGIN/v4/$path")
            .header("Referer", HOME).header("X-Requested-With", "XMLHttpRequest")
            .post(params.toString().toRequestBody("application/json".toMediaType()))
        if (auth.isNotBlank()) req.header("Authorization", "bearer$auth")
        // Cancelling a stale date or room query must release the session lock without waiting for its timeout.
        val response = transport.fetch(req.build(), 4 * 1024 * 1024)
        checkOwner()
        if (response.status == 401 || response.status == 403) return JSONObject().put("code", 401)
        if (response.status !in 200..299) throw IOException()
        val type = response.headers["Content-Type"]?.toMediaTypeOrNull()
        return JSONObject(response.bytes.toResponseBody(type).string())
    }

    private suspend fun signIn() {
        val cas = callback().encodedFragment?.substringAfter('?', "")?.let {
            "$ORIGIN/?$it".toHttpUrl().queryParameter("cas")
        }?.takeIf(String::isNotBlank) ?: throw SeatError("学校未返回预约授权")
        val member = post("login/user", JSONObject().put("cas", cas)).optJSONObject("data")?.optJSONObject("member")
        if (member == null || member.optString("id") != owner || member.optString("token").isBlank()) {
            throw SeatError("空间预约账号核对失败，请重新登录校园账号")
        }
        currentCoroutineContext().ensureActive()
        checkOwner()
        token = member.getString("token")
    }

    fun source() = SdjuSeatSource(::read)

    // Serialize token renewal, not an entire sequence of queries. A second window can run between calls.
    private suspend fun read(path: String, params: JSONObject): Any = lock.withLock {
        checkOwner()
        currentCoroutineContext().ensureActive()
        if (token.isBlank()) signIn()
        var reply = post(path, params, token)
        if (reply.optInt("code") == 401 || reply.optString("message").contains("登录")) {
            token = ""
            signIn()
            reply = post(path, params, token)
        }
        currentCoroutineContext().ensureActive()
        checkOwner()
        if (reply.optString("code") != "0") throw SeatError("学校暂未提供此项数据，请稍后重试")
        reply.get("data")
    }
}
