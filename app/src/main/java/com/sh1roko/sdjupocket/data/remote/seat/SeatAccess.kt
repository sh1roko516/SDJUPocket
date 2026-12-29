package com.sh1roko.sdjupocket.data.remote.seat

import com.sh1roko.sdjupocket.core.common.boundedJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

/** Host-owned boundaries for the read session and the separately authorized booking form. */
internal object SeatAccess {
    private val reads = setOf(
        "index/subscribe", "seminar/reneges", "seminar/books", "member/seatRenege", "member/seat",
        "seminar/siftdate", "space/pcTopFor", "seminar/index", "seminar/list", "space/pick",
        "seminar/seminar", "Space/map", "Space/seat",
    )
    private val menus = setOf("space", "seat", "current", "profile/area-record", "profile/seat-record")
    private const val ID = "[0-9a-zA-Z_-]{1,64}"
    private const val SELECTION = """\?id=$ID&date=\d{4}-\d{2}-\d{2}"""
    private val seat = Regex("seat/appointment$SELECTION(?:&seat_id=$ID)?")
    private val room = Regex("space/apply$SELECTION")

    fun checkRead(path: String) {
        if (path !in reads) throw SeatError("暂不支持此预约查询，请更新应用")
    }

    fun acceptsForm(route: String) = route in menus || seat.matches(route) || room.matches(route)

    fun authorization(url: HttpUrl): String {
        fun invalid(): Nothing = throw SeatError("学校未返回有效的预约授权")
        if (!SeatClient.trusted(url) || url.encodedPath != "/h5/index.html") invalid()
        val fragment = url.encodedFragment ?: invalid()
        if (!fragment.substringBefore('?').startsWith("/cas")) invalid()
        val query = fragment.substringAfter('?', "")
        return "${SeatClient.ORIGIN}/?$query".toHttpUrl().queryParameterValues("cas").singleOrNull()
            ?.takeIf { it.isNotBlank() && it != "null" } ?: invalid()
    }

    fun decode(text: String): JSONObject = try {
        boundedJsonObject(text, maxDepth = 24)
    } catch (_: IllegalArgumentException) {
        throw SeatError("学校返回的预约数据格式异常，请稍后重试")
    }

    fun verifiedToken(reply: JSONObject, owner: String): String {
        val member = reply.optJSONObject("data")?.optJSONObject("member")
        val token = member?.opt("token") as? String
        // Older login responses can omit the status. An explicit error never establishes a session.
        if ((reply.has("code") && reply.optString("code") != "0") ||
            owner.isBlank() || member?.optString("id") != owner ||
            token.isNullOrBlank() || token == "null" || token.any { it !in '!'..'~' }
        ) throw SeatError("空间预约账号核对失败，请重新登录校园账号")
        return token
    }
}
