package com.sh1roko.sdjupocket.data.model

/** 教务登录态失效（idToken 过期且无法自动续期） */
class ScheduleAuthExpiredException(message: String) : Exception(message)

/**
 * 一次课表读取的结果。
 *
 * @param updatedAt 数据写入本地缓存的时间（毫秒）；[fromCache] 为 true 表示本次展示的是缓存
 * @param error 后台刷新失败时的原因（有缓存时只作为小字提示，不阻断展示）
 */
data class ScheduleLoadResult(
    val schedule: ScheduleIndex,
    val updatedAt: Long,
    val fromCache: Boolean,
    val error: String? = null,
)

/** 教务接口异常 */
class JwglException(message: String) : Exception(message)
