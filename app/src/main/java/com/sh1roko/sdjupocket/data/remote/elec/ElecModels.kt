package com.sh1roko.sdjupocket.data.remote.elec

/** 电机一卡通 电费接口异常 */
class ElecException(message: String) : Exception(message)

/** wx.login code 换来的短时 JWT（约 2 小时） */
data class ElecAuthToken(
    val token: String,
    val expiresAtMillis: Long,
)

/** queryroominfo 返回的房间/剩余电量信息 */
data class ElecRoomInfo(
    val roomNo: String,
    val roomName: String,
    val restElecDegree: Double,
    val roomId: String,
    val buiId: String,
    val ssdm: String,
)

/** elecflow/list 的一条抄表记录 */
data class ElecFlowPoint(
    /** 抄表日期 yyyy-MM-dd */
    val date: String,
    /** 抄表时间原文，如 2026-10-21 09:25:00 */
    val jlsj: String,
    /** 抄表日期的前一天用电量（度） */
    val yesterdayUsage: Double,
    /** 总读数 */
    val totalReading: Double,
    /** 已用电量读数 */
    val usedReading: Double,
)

/**
 * 由房间号推导 elecflow 的 ssdm（楼栋#房间）。
 *
 * 规则（用户确认）：6 位数字，首位 1，第 2-3 位公寓号，第 4-6 位房间号，
 * 例如 122214 -> 22#214；留学生公寓 236428 -> 36#428（与 queryroominfo 返回的 roomName 对照后可纠正）。
 */
internal fun deriveSsdm(roomNo: String, roomName: String): String {
    val name = roomName.trim()
    if (name.contains('#')) return name
    val digits = roomNo.filter { it.isDigit() }
    if (digits.length == 6) {
        val building = digits.substring(1, 3)
        val room = digits.substring(3, 6)
        if (digits.startsWith("236")) {
            // 留学生公寓：前三位 236，后三位为房间号
            return "36#" + digits.substring(3, 6)
        }
        return building + "#" + room
    }
    if (name.isNotEmpty()) return name
    return roomNo
}
