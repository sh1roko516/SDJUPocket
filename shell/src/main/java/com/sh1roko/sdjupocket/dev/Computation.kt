package com.sh1roko.sdjupocket.dev

/** The only input besides the source is the current plugin's own non-secret preferences. */
internal data class Computation(val source: ByteArray, val preferences: ByteArray) {
    init {
        require(source.size in 1..128 * 1024 && preferences.size in 2..16 * 1024)
    }
}

internal sealed interface ComputeResult {
    data class Text(val value: String) : ComputeResult
    enum class Failure(val hint: String) : ComputeResult {
        SCRIPT("脚本有语法错误或执行时遇到异常"),
        TIMEOUT("计算超时，已停止本次运行"),
        LIMIT("计算超出资源限制，已停止本次运行"),
        CONTRACT("请检查 compute 入口，返回值应为 1 至 4096 字节的纯文本"),
        UNAVAILABLE("隔离进程无法启动或已退出，请重新运行"),
    }

    companion object {
        const val MAX_REPLY = 4097
        fun decode(reply: ByteArray): ComputeResult {
            if (reply.size !in 1..MAX_REPLY) return Failure.CONTRACT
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
