package com.sh1roko.sdjupocket.data.model

/** CAS 登录成功后返回的 TGT / ticket */
data class CasTicket(val tgt: String, val ticket: String)

/** mportal 上的学生信息 */
data class MportalUser(
    val userName: String,
    val loginName: String,
)

/** CAS 登录失败（账号密码错误 / 需要验证码等） */
class CasException(message: String) : Exception(message)

/** mportal 会话或接口异常 */
class MportalException(message: String) : Exception(message)

/** 达达码（内容为二维码 payload） */
data class DadaCode(
    val qrcode: String,
    val code: String,
)
