package com.sh1roko.sdjupocket.data.model

/** CAS 登录成功后返回的 TGT / ticket */
data class CasTicket(val tgt: String, val ticket: String)

/** mportal 上的学生信息 */
data class MportalUser(
    val userName: String,
    val loginName: String,
)

/**
 * 会话无法自动续期，需要用户手动登录。
 *
 * 只在两种情况下抛出：账号密码真的失效（CAS PASSERROR/NOUSER）或触发图形验证码，
 * 其它会话过期都会由 SessionManager 静默续期，不会冒到 UI。
 */
class AuthExpiredException(message: String) : Exception(message)

/** CAS 登录失败（账号密码错误 / 需要验证码等） */
class CasException(message: String) : Exception(message)

/** mportal 会话或接口异常 */
class MportalException(message: String) : Exception(message)

/** 达达码（内容为二维码 payload） */
data class DadaCode(
    val qrcode: String,
    val code: String,
)
