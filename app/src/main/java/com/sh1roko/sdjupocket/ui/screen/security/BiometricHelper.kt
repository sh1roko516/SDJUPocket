package com.sh1roko.sdjupocket.ui.screen.security

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal

/**
 * 生物识别封装。
 *
 * 为什么不用 androidx.biometric：它的 BiometricPrompt 只能构造于 FragmentActivity / Fragment，
 * 而本项目 MainActivity 继承的是 ComponentActivity（未引入 Fragment）。这里直接用系统
 * android.hardware.biometrics.BiometricPrompt（API 28+，MEIZU 20 / Android 16 可用），
 * 避免为了一个开关把整个 Activity 体系换成 AppCompat。
 * 若后续 MainActivity 改为 FragmentActivity，可仅替换本文件实现。
 */
object BiometricHelper {

    /**
     * 设备是否具备可用的生物识别（有硬件且已录入）。
     * API 29 (Q) 起才有公开的 BiometricManager；本项目目标设备为 Android 16，
     * 更老的系统（26~28）直接按「不支持」处理，仍可用 PIN 兜底。
     */
    fun isAvailable(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val manager = context.getSystemService(BiometricManager::class.java) ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            manager.canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            ) == BiometricManager.BIOMETRIC_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            manager.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
        }
    }

    /**
     * 拉起系统生物识别弹窗。
     * @param onFailed 取消 / 识别失败 / 系统错误都会回调，参数是给用户看的原因。
     */
    fun authenticate(
        activity: Activity,
        subtitle: String,
        onSuccess: () -> Unit,
        onFailed: (String) -> Unit,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            onFailed("当前系统版本不支持生物识别")
            return
        }
        val executor = activity.mainExecutor
        val builder = BiometricPrompt.Builder(activity)
            .setTitle("口袋电机")
            .setSubtitle(subtitle)
            .setNegativeButton("取消", executor) { _, _ -> onFailed("已取消") }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
        }
        builder.build().authenticate(
            CancellationSignal(),
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onFailed(errString.toString())
                }
            },
        )
    }

    /** 从任意 Context 里取宿主 Activity（Compose 的 LocalContext 可能是 ContextThemeWrapper）。 */
    fun findActivity(context: Context): Activity? {
        var current: Context? = context
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }
}