package com.sh1roko.sdjupocket.data.remote.elec

import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/**
 * 电机一卡通（xncard）电费接口客户端（M9b）。
 *
 * 鉴权：所有 openservice miniprogram 接口都需要头 sw-authorization: Bearer <JWT>；
 * JWT 只能由微信小程序 wx.login 的 code 换取（/openservice/wechatauth/token），
 * 所以本客户端只负责「给定 token / code 后」的请求与解析，token 由 LSPosed 模块桥接。
 *
 * 契约见 docs/API-NOTES-elec.md。
 */
class ElecWxClient(private val http: OkHttpClient) {

    /** wx.login code -> JWT（约 2 小时） */
    @Throws(ElecException::class)
    fun exchangeCode(code: String): ElecAuthToken {
        if (code.isBlank()) throw ElecException("wx.login code 为空")
        val body = JSONObject().apply { put("code", code) }.toString()
        val root = post(PATH_TOKEN, body, token = null)
        ensureOk(root, "换取令牌失败")
        val data = root.optJSONObject("data") ?: throw ElecException("换取令牌失败：data 为空")
        val token = data.optString("token")
        if (token.isEmpty()) throw ElecException("换取令牌失败：token 为空")
        val expire = data.optLong("expiretime", 0L).let { normalizeExpireMillis(it) }
        return ElecAuthToken(token = token, expiresAtMillis = expire)
    }

    /** 核对令牌绑定的校园账号，不从未验签的 JWT 推断身份。 */
    fun accountStudentNo(token: String): String {
        val root = post("/openservice/miniprogram/accountinfo", "{}", token)
        ensureOk(root, "查询账号失败")
        return root.optJSONObject("data")?.optString("stuempno")?.trim().orEmpty()
    }

    internal fun cardBalance(token: String, owner: String) = MiniCardParser.balance(
        post("/openservice/miniprogram/accountinfo", "{}", token), owner,
    )

    internal fun paymentCode(token: String) = MiniCardParser.code(
        post("/openservice/miniprogram/offline", "{}", token),
    )

    internal fun paymentNotice(token: String, code: String) = MiniCardParser.notice(
        post("/openservice/miniprogram/queryQrcodeNotify", JSONObject().put("qrcode", code).toString(), token),
    )

    /** 查询房间剩余电量等信息 */
    @Throws(ElecException::class)
    fun queryRoom(roomNo: String, token: String): ElecRoomInfo {
        if (roomNo.isBlank()) throw ElecException("房间号为空")
        val body = JSONObject().apply {
            put("elcsysid", "1")
            put("areaid", "1")
            put("roomid", roomNo)
            put("buildid", "1")
        }.toString()
        val root = post(PATH_QUERY_ROOM, body, token)
        ensureOk(root, "查询房间电量失败")
        val data = root.optJSONObject("data") ?: throw ElecException("查询房间电量失败：data 为空")
        ensureOk(data, "查询房间电量失败")
        val rest = data.optDouble("restElecDegree", Double.NaN)
        if (!rest.isFinite()) throw ElecException("接口未返回剩余电量（房间可能未绑定电控系统）")
        return ElecRoomInfo(
            roomNo = data.optString("roomname").ifEmpty { data.optString("roomName") }.ifEmpty { roomNo },
            roomName = data.optString("roomName"),
            restElecDegree = rest,
            roomId = data.optString("roomId"),
            buiId = data.optString("buiId"),
            ssdm = deriveSsdm(roomNo, data.optString("roomName")),
        )
    }

    /** 查询某月的每日用电流水（按抄表时间升序） */
    @Throws(ElecException::class)
    fun elecFlow(ssdm: String, month: YearMonth, token: String): List<ElecFlowPoint> {
        if (ssdm.isBlank()) throw ElecException("楼栋房间号（ssdm）为空")
        val start = month.atDay(1).format(DATE_FORMAT)
        val end = month.atEndOfMonth().format(DATE_FORMAT)
        val body = JSONObject().apply {
            put("startdate", start)
            put("enddate", end)
            put("pageno", 1)
            put("pagesize", 31)
            put("ssdm", ssdm)
        }.toString()
        val root = post(PATH_ELEC_FLOW, body, token)
        ensureOk(root, "查询用电流水失败")
        val list = root.optJSONObject("data")?.optJSONArray("list")
            ?: throw ElecException("用电流水缺少记录列表")
        val result = ArrayList<ElecFlowPoint>(list.length())
        for (index in 0 until list.length()) {
            val item = list.optJSONObject(index) ?: throw ElecException("用电流水记录无效")
            val jlsj = item.optString("jlsj")
            val date = jlsj.take(10)
            val day = runCatching { LocalDate.parse(date) }.getOrNull()
            if (day == null || YearMonth.from(day) != month) throw ElecException("用电流水日期无效")
            result.add(
                ElecFlowPoint(
                    date = date,
                    jlsj = jlsj,
                    yesterdayUsage = item.optDouble("yestdayusage").takeIf { it.isFinite() && it >= 0 } ?: -1.0,
                    totalReading = item.optDouble("zdl"),
                    usedReading = item.optDouble("yydl"),
                ),
            )
        }
        return result.sortedBy { it.date }
    }

    // ---------------- HTTP ----------------

    private fun post(path: String, jsonBody: String, token: String?): JSONObject {
        val builder = Request.Builder()
            .url(BASE + path)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .post(jsonBody.toRequestBody(JSON))
        if (!token.isNullOrEmpty()) {
            val authorization = if (token.startsWith("Bearer ", ignoreCase = true)) token else "Bearer $token"
            builder.header("sw-authorization", authorization)
        }
        val text = http.newCall(builder.build()).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                if (response.code == 401 || response.code == 403) {
                    com.sh1roko.sdjupocket.data.session.DebugTrace.log(
                        "ELEC HTTP " + response.code,
                    )
                    throw ElecException("令牌无效或已过期（HTTP " + response.code + "）")
                }
                throw ElecException("电费接口失败（HTTP " + response.code + "）")
            }
            body
        }
        if (text.isBlank()) throw ElecException("电费接口返回空响应")
        return runCatching { JSONObject(text) }.getOrElse {
            throw ElecException("电费接口返回非 JSON")
        }
    }

    /** retcode 兼容字符串 / 数字；0 表示成功 */
    private fun ensureOk(json: JSONObject, action: String) {
        val value = json.opt("retcode")
        val ok = when (value) {
            is Number -> value.toInt() == 0
            is String -> value.trim() == "0" || value.trim().equals("success", ignoreCase = true)
            else -> true
        }
        if (!ok) {
            throw ElecException(action + "（服务端拒绝请求）")
        }
    }

    /** expiretime 可能是秒或毫秒；统一成毫秒 */
    private fun normalizeExpireMillis(value: Long): Long {
        if (value <= 0L) return System.currentTimeMillis() + DEFAULT_TTL_MILLIS
        return if (value < 10_000_000_000L) value * 1000L else value
    }

    private companion object {
        const val BASE = "https://xncard.sdju.edu.cn"
        const val PATH_TOKEN = "/openservice/wechatauth/token"
        const val PATH_QUERY_ROOM = "/openservice/miniprogram/queryroominfo"
        const val PATH_ELEC_FLOW = "/openservice/miniprogram/elecflow/list"
        const val DEFAULT_TTL_MILLIS = 2L * 60L * 60L * 1000L
        val JSON = "application/json; charset=utf-8".toMediaType()
        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd")
    }
}
