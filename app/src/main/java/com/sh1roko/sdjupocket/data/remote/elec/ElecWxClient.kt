package com.sh1roko.sdjupocket.data.remote.elec

import com.sh1roko.sdjupocket.core.common.boundedJsonObject
import com.sh1roko.sdjupocket.data.remote.USER_AGENT
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/**
 * 电机一卡通客户端。由宿主管理小程序凭据与请求，房间和抄表数据交给学校适配器。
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
        val token = (data.opt("token") as? String)?.trim().orEmpty()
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
        return ElecPayloadParser.room(roomNo, root)
    }

    /** 只返回校验完整的月份，翻页前后均复核当前任务与账号。 */
    @Throws(ElecException::class)
    fun elecFlow(
        ssdm: String,
        month: YearMonth,
        token: String,
        checkCurrent: () -> Unit = {},
    ): List<ElecFlowPoint> {
        if (ssdm.isBlank()) throw ElecException("楼栋房间号（ssdm）为空")
        val start = month.atDay(1).format(DATE_FORMAT)
        val end = month.atEndOfMonth().format(DATE_FORMAT)
        return ElecPayloadParser.month(month, ssdm) { page, size ->
            checkCurrent()
            val body = JSONObject().apply {
                put("startdate", start)
                put("enddate", end)
                put("pageno", page)
                put("pagesize", size)
                put("ssdm", ssdm)
            }.toString()
            val root = post(PATH_ELEC_FLOW, body, token)
            checkCurrent()
            ensureOk(root, "查询用电流水失败")
            root
        }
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
            if (!response.isSuccessful) {
                if (response.code == 401 || response.code == 403) {
                    com.sh1roko.sdjupocket.data.session.DebugTrace.log(
                        "ELEC HTTP " + response.code,
                    )
                    throw ElecException("令牌无效或已过期（HTTP " + response.code + "）")
                }
                throw ElecException("电费接口失败（HTTP " + response.code + "）")
            }
            val body = response.body ?: throw ElecException("电费接口返回空响应")
            if (body.source().request(MAX_RESPONSE_BYTES + 1)) throw ElecException("电费接口响应过大")
            body.string()
        }
        if (text.isBlank()) throw ElecException("电费接口返回空响应")
        return try {
            boundedJsonObject(text, maxDepth = 24)
        } catch (_: IllegalArgumentException) {
            throw ElecException("电费接口响应格式异常")
        }
    }

    /** retcode 兼容字符串 / 数字；0 表示成功 */
    private fun ensureOk(json: JSONObject, action: String) {
        val value = json.opt("retcode")
        val ok = when (value) {
            is Number -> value.toDouble() == 0.0
            is String -> value.trim() == "0" || value.trim().equals("success", ignoreCase = true)
            null -> true
            else -> false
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
        const val MAX_RESPONSE_BYTES = 1024L * 1024L
        const val BASE = "https://xncard.sdju.edu.cn"
        const val PATH_TOKEN = "/openservice/wechatauth/token"
        const val PATH_QUERY_ROOM = "/openservice/miniprogram/queryroominfo"
        const val PATH_ELEC_FLOW = "/openservice/miniprogram/elecflow/list"
        const val DEFAULT_TTL_MILLIS = 2L * 60L * 60L * 1000L
        val JSON = "application/json; charset=utf-8".toMediaType()
        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd")
    }
}
