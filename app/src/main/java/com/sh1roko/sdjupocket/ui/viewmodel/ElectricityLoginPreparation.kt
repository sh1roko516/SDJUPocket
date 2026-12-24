package com.sh1roko.sdjupocket.ui.viewmodel

import com.sh1roko.sdjupocket.data.runtime.ElectricityRuntime
import com.sh1roko.sdjupocket.data.runtime.LoginChallenge
import com.sh1roko.sdjupocket.data.runtime.RuntimeApkImporter.Result
import com.sh1roko.sdjupocket.data.runtime.RuntimeFailure
import com.sh1roko.sdjupocket.data.runtime.RuntimeResult
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal sealed interface LoginPreparation {
    class Ready(val challenge: LoginChallenge) : LoginPreparation
    class Failed(val message: String) : LoginPreparation
}

/** One foreground action, from an optional file selection to a single QR challenge. */
internal suspend fun prepareElectricityLogin(
    runtime: ElectricityRuntime,
    importApk: (suspend () -> Result)?,
    current: () -> Boolean,
    onStarting: () -> Unit,
): LoginPreparation {
    suspend fun stillCurrent(): Boolean {
        currentCoroutineContext().ensureActive()
        return current()
    }
    val stale = LoginPreparation.Failed("校园账号已变更，请重新登录")
    if (!stillCurrent()) return stale
    if (importApk != null) {
        val error = when (importApk()) {
            Result.READY -> null
            Result.UNSUPPORTED_DEVICE -> "当前设备暂不支持此运行时"
            Result.INVALID_FILE -> "无法读取安装包，请重新选择"
            Result.FILE_TOO_LARGE -> "安装包过大，请重新选择"
            Result.UNRECOGNIZED_PACKAGE -> "未识别的安装包，请检查版本和文件完整性"
            Result.UNSUPPORTED_HOST -> "此版本暂不支持在口袋电机内登录"
            Result.IO_ERROR -> "读取安装包失败，请检查存储空间并重试"
        }
        if (!stillCurrent()) return stale
        // Never fall back to an older active package when the selected one fails.
        if (error != null) return LoginPreparation.Failed(error)
    }
    val initialized = runtime.initialize()
    if (!stillCurrent()) return stale
    if (initialized !is RuntimeResult.Success) {
        return LoginPreparation.Failed("运行时不可用，请重新选择安装包")
    }
    onStarting()
    val result = runtime.startLogin()
    if (!stillCurrent()) return stale
    return when (result) {
        is RuntimeResult.Success -> LoginPreparation.Ready(result.value)
        is RuntimeResult.Failure -> LoginPreparation.Failed(
            if (result.reason == RuntimeFailure.NO_LOGIN_CHANNEL) "当前没有可用的微信登录渠道，请稍后重试"
            else "无法生成二维码，请重试",
        )
    }
}
