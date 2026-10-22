package com.sh1roko.sdjupocket.data.repository

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * 把网络异常翻译成用户能看懂的一句话。
 *
 * 页面约定：有本地缓存时不要展示 "Failed to connect to /127.0.0.1:1" 这类原始异常文本，
 * 统一显示「网络不可用，显示的是本地缓存」；其它异常保留原信息便于排查。
 */
internal object ErrorMessages {

    /**
     * 只有异常 message（没有 Throwable 对象）时的兜底映射，例如
     * AuthExpiredException("自动续期失败：Failed to connect to ...") 或接口返回的原始错误串。
     */
    fun text(message: String?): String? {
        if (message.isNullOrBlank()) return null
        val lower = message.lowercase()
        return when {
            lower.contains("failed to connect") ||
                lower.contains("timeout") ||
                lower.contains("unable to resolve host") ||
                lower.contains("unknownhost") ||
                lower.contains("connection refused") ||
                lower.contains("network is unreachable") ||
                lower.contains("broken pipe") ||
                lower.contains("sslhandshake") -> "网络不可用，请检查网络"

            lower.contains("authexpired") -> "需要重新登录"
            else -> message
        }
    }

    fun friendly(error: Throwable?): String? {
        if (error == null) return null
        return when (error) {
            is ConnectException,
            is SocketTimeoutException,
            is UnknownHostException,
            is NoRouteToHostException,
            -> "网络不可用，显示的是本地缓存"

            else -> error.message ?: error.javaClass.simpleName
        }
    }
}
