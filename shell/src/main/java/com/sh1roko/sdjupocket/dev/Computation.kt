package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.platform.runtime.NativePage

/** Input JSON carries private preferences and, for service calls, the authorized request. */
internal data class Computation(val source: ByteArray, val preferences: ByteArray, val extendedResult: Boolean = false) {
    init {
        require(source.size in 1..128 * 1024 && preferences.size in 2..32 * 1024)
    }
}

internal sealed interface ComputeResult {
    data class Text(val value: String) : ComputeResult
    // Only the host can construct this result, after validating a frame and committing the action.
    class Page(
        val content: NativePage,
        val ownerDigest: String,
        val generation: Long,
        val schoolSession: String?,
        val proposal: SchoolProposal? = null,
    ) : ComputeResult
    enum class Failure(val hint: String) : ComputeResult {
        SCRIPT("脚本有语法错误或执行时遇到异常"),
        TIMEOUT("计算超时，已停止本次运行"),
        LIMIT("计算超出资源限制，已停止本次运行"),
        CONTRACT("请检查插件入口，返回值应为 1 至 4096 字节的纯文本"),
        UNAVAILABLE("隔离进程无法启动或已退出，请重新运行"),
        SOURCE("请先在插件设置中选择并授权可用的服务来源"),
        SERVICE("服务调用未完成，本次数据更改已放弃"),
        PAGE("插件返回的页面无效，本次更改已放弃"),
        STALE("插件或授权已变化，请重新打开页面"),
        LEARNING_DENIED("请在学习通账号页授权适配器和使用记录的页面"),
        SCHOOL_DENIED("学校请求未获许可，请检查适配器与账号授权"),
        SCHOOL_EXPIRED("请先登录或选择学校账号，并授予相应查询权限"),
        SCHOOL_REAUTH("请前往学校账号。查询成绩或考试请点「连接考试与成绩」，查询课表请重新登录并授权"),
        SCHOOL_TERM("教务系统尚未返回可用的学期课表，请切回原学期或稍后重试"),
        SCHOOL_UNAVAILABLE("学校查询暂时不可用，请稍后重试"),
        SELECTION_DAMAGED("模拟选课记录损坏，请到「设置 → 学校账号」重置该账号的模拟选课记录"),
        STORAGE("插件数据未能保存，请检查存储空间或重新运行"),
        DAMAGED("本地服务记录损坏，请在插件管理中重置损坏的记录"),
    }

    companion object {
        const val MAX_REPLY = 4097
        const val SERVICE_REPLY = 12 * 1024 + 1

        fun decode(reply: ByteArray, limit: Int = MAX_REPLY): ComputeResult {
            if (reply.size !in 1..limit) return Failure.CONTRACT
            if (reply[0].toInt() != 0 && reply.size != 1) return Failure.CONTRACT
            return when (reply.first().toInt()) {
                0 -> {
                    val text = try {
                        reply.decodeToString(1, throwOnInvalidSequence = true)
                    } catch (_: CharacterCodingException) {
                        return Failure.CONTRACT
                    }
                    if (text.isBlank() || text.count { it == '\n' } > 31 ||
                        text.any { (it.isISOControl() && it != '\n') || it in '\u202a'..'\u202e' ||
                            it in '\u2066'..'\u2069' || it == '\u2028' || it == '\u2029' }
                    ) return Failure.CONTRACT
                    Text(text)
                }
                1 -> Failure.SCRIPT
                2 -> Failure.TIMEOUT
                3 -> Failure.LIMIT
                4 -> Failure.CONTRACT
                5 -> Failure.UNAVAILABLE
                else -> Failure.CONTRACT
            }
        }
    }
}
