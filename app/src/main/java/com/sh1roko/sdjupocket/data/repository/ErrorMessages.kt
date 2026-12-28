package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.AtrustException
import com.sh1roko.sdjupocket.data.model.AuthExpiredException
import com.sh1roko.sdjupocket.data.model.CasException
import com.sh1roko.sdjupocket.data.model.DataSourceUnavailableException
import com.sh1roko.sdjupocket.data.model.EpayException
import com.sh1roko.sdjupocket.data.model.JwglException
import com.sh1roko.sdjupocket.data.model.MportalException
import com.sh1roko.sdjupocket.data.model.ScheduleAuthExpiredException
import com.sh1roko.sdjupocket.data.model.SchoolScheduleError
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.json.JSONException

/** Show only host-authored failures. HTTP and parser diagnostics can contain private fields. */
internal object ErrorMessages {
    private fun networkFailure(message: String?): Boolean {
        val lower = message?.lowercase() ?: return false
        return lower.contains("failed to connect") ||
                lower.contains("timeout") ||
                lower.contains("unable to resolve host") ||
                lower.contains("unknownhost") ||
                lower.contains("connection refused") ||
                lower.contains("network is unreachable") ||
                lower.contains("broken pipe") ||
                lower.contains("sslhandshake")
    }

    fun friendly(error: Throwable?, cached: Boolean = false): String? {
        if (error == null) return null
        return when (error) {
            is ConnectException,
            is SocketTimeoutException,
            is UnknownHostException,
            is NoRouteToHostException,
            -> if (cached) "网络不可用，显示的是本地缓存" else "网络不可用，请检查网络后重试"

            is JSONException -> "无法识别服务返回的数据，请稍后重试"
            is ScheduleAuthExpiredException, is AuthExpiredException -> "需要重新登录"
            is AtrustException, is CasException, is EpayException, is MportalException,
            is JwglException, is SchoolScheduleError, is DataSourceUnavailableException -> error.message ?: "加载失败，请稍后重试"
            else -> if (networkFailure(error.message)) {
                if (cached) "网络不可用，显示的是本地缓存" else "网络不可用，请检查网络后重试"
            } else "加载失败，请稍后重试"
        }
    }
}
