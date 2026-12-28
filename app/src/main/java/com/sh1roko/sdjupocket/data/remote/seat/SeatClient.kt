package com.sh1roko.sdjupocket.data.remote.seat

import com.sh1roko.sdjupocket.core.network.BoundedTransport
import com.sh1roko.sdjupocket.core.network.handleNetworkDenial
import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
import org.json.JSONArray
import org.json.JSONObject

internal class SeatError(val hint: String) : IOException()

/** In-memory session for one campus identity. Only the school's booking form can create or cancel. */
internal class SeatClient(private val session: SessionStore, private val credentials: CredentialStore) {
    private val owner = session.loginName
    private val generation = session.generation
    private val lock = Mutex()
    private var token = ""
    private val http = OkHttpClient.Builder().handleNetworkDenial().followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(15, TimeUnit.SECONDS).build()
    private val transport = BoundedTransport(http)

    private fun checkOwner() {
        if (owner.isBlank() || owner != session.loginName || generation != session.generation) {
            throw SeatError("校园账号已切换，请重新进入座位预约")
        }
    }

    // Each CAS exchange uses a fresh cookie jar. Never share the portal's cookies with the reader.
    private suspend fun callback(): HttpUrl {
        val saved = credentials.load()?.takeIf { it.first == session.username }
            ?: throw SeatError("请重新登录校园账号，或使用学校预约页")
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
        fun get(url: HttpUrl) = client.newCall(Request.Builder().url(url).build()).execute()
        get(service).close()
        checkOwner()
        currentCoroutineContext().ensureActive()
        val ticket = CasClient(client).login(saved.first, saved.second, service.toString()).ticket
        var url = service.newBuilder().addQueryParameter("ticket", ticket).build()
        repeat(5) {
            checkOwner()
            currentCoroutineContext().ensureActive()
            url = get(url).use { response ->
                response.header("Location")?.let(url::resolve)?.takeIf { trusted(it) }
                    ?: throw SeatError("学校认证未完成，请重试或打开学校预约页")
            }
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
            throw SeatError("空间预约账号核对失败，请通过学校预约页确认")
        }
        currentCoroutineContext().ensureActive()
        checkOwner()
        token = member.getString("token")
    }

    private suspend fun read(path: String, params: JSONObject = JSONObject()): Any {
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
        if (reply.optString("code") != "0") throw SeatError("学校暂未提供此项数据，请重试或打开学校预约页")
        return reply.get("data")
    }

    suspend fun formLogin(): String = withContext(Dispatchers.IO) {
        lock.withLock { checkOwner(); callback().toString() }
    }

    suspend fun load(query: SeatQuery): SeatPage = withContext(Dispatchers.IO) {
        lock.withLock {
            checkOwner()
            val date = query.day ?: LocalDate.now(ZoneId.of("Asia/Shanghai"))
            val input = JSONObject().put("type", query.recordKinds[query.recordKind].first)
                .put("page", query.page).put("limit", 10)
            when (query.tab) {
                SeatTab.Current -> SeatParser.current(read("index/subscribe") as JSONArray)
                SeatTab.History, SeatTab.Breaches ->
                    SeatParser.records(read(query.recordPath, input) as JSONObject, query)
                SeatTab.Book -> if (query.room) {
                    val days = SeatParser.dates(read("seminar/siftdate") as JSONArray)
                    val day = days.choose(date)
                    val sites = SeatParser.buildings(read("seminar/index", JSONObject().put("day", day.toString())) as JSONArray)
                    val site = sites.find { it.first == query.building } ?: sites.firstOrNull()
                    val ids = JSONArray().apply { if (site != null) put(site.first) }
                    val body = JSONObject().put("premises", ids).put("floor", JSONArray())
                        .put("category", JSONArray()).put("boutique", JSONArray()).put("name", "")
                        .put("room", "").put("members", "").put("date", day.toString()).put("page", query.page)
                    SeatParser.rooms(read("seminar/list", body) as JSONObject, days, day)
                        .copy(buildings = sites, building = site?.first.orEmpty())
                } else {
                    val top = read("space/pcTopFor", JSONObject().put("day", date.toString())) as JSONObject
                    val days = SeatParser.dates(top.getJSONArray("date"))
                    val day = days.choose(date)
                    val body = JSONObject().put("premisesIds", JSONArray()).put("categoryIds", JSONArray())
                        .put("storeyIds", JSONArray()).put("boutiqueIds", JSONArray()).put("date", day.toString())
                    SeatParser.areas(read("space/pick", body) as JSONObject, days, day)
                }
            }
        }
    }

    suspend fun availability(selection: Selection, period: Period?): Availability = withContext(Dispatchers.IO) {
        lock.withLock {
            val input = JSONObject().put("id", selection.place.id)
            val date = selection.day
            if (selection.room) {
                SeatParser.roomNotes(read("seminar/seminar", input.put("day", date.toString())) as JSONObject, date)
            } else {
                val periods = SeatParser.periods(read("Space/map", input) as JSONObject, date)
                val time = period?.takeIf { it in periods } ?: periods.firstOrNull()
                if (time == null) return@withLock Availability()
                input.put("day", date.toString()).put("start_time", time.start).put("end_time", time.end)
                    .put("label_id", "").put("begdate", "").put("enddate", "")
                val spots = SeatParser.spots(read("Space/seat", input) as JSONObject)
                Availability(periods, spots)
            }
        }
    }

    companion object {
        const val ORIGIN = "https://zwyy.sdju.edu.cn"
        const val HOME = "$ORIGIN/h5/index.html"
        private val service = "$ORIGIN/v4/login/cas".toHttpUrl()
        fun trusted(url: HttpUrl) = url.isHttps && url.host == service.host && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty()
    }
}

private fun List<LocalDate>.choose(day: LocalDate) = firstOrNull { it == day } ?: firstOrNull()
    ?: throw SeatError("暂时没有开放预约的日期")
