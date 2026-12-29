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
