package com.sh1roko.sdjupocket.data.model

/** 教务登录态失效（idToken 过期且无法自动续期） */
class ScheduleAuthExpiredException(message: String) : Exception(message)

/** 教务接口异常 */
class JwglException(message: String) : Exception(message)
