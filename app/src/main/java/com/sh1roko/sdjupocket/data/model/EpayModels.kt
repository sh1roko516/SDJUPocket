package com.sh1roko.sdjupocket.data.model

/** aTrust 登录失败 */
class AtrustException(message: String) : Exception(message)

/** epay（校园卡/电费）请求或解析失败 */
class EpayException(message: String) : Exception(message)

/** 校园卡余额 */
data class EpayBalance(
    val account: String,
    val balance: Double,
    val raw: String,
)

/** 校园卡单笔流水 */
data class EpayTransaction(
    val billNo: String,
    val date: String,     // yyyy.MM.dd
    val time: String,     // HHmmss
    val type: String,     // POS消费 / 微信充值 ...
    val peer: String,     // 商户/对方
    val amount: Double,
    val payWay: String,
    val status: String,
)

/** 宿舍剩余电量 */
data class ElectricBill(
    val roomName: String,
    val meterCode: String,
    /** 为空表示接口返回 retcode=0 但没有电量字段（房间未接入电控系统等） */
    val restDegree: Double?,
    val rawJson: String,
)
