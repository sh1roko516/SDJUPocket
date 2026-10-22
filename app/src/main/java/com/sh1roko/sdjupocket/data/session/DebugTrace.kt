package com.sh1roko.sdjupocket.data.session

import android.content.Context
import com.sh1roko.sdjupocket.BuildConfig
import java.io.File

/**
 * 仅 debug 包的会话诊断日志（落 filesDir/session_debug.log）。
 *
 * 目的：验证静默续期时，很多机型（如魅族）会屏蔽应用 logcat，
 * 无法确认「凭据解密失败 / CAS 失败 / 续期成功」到底卡在哪一步。
 * release 包里 [log] 直接返回，不产生任何文件。
 */
object DebugTrace {

    private var file: File? = null

    fun init(context: Context) {
        if (!BuildConfig.DEBUG) return
        file = File(context.applicationContext.filesDir, "session_debug.log")
    }

    fun log(message: String) {
        if (!BuildConfig.DEBUG) return
        val target = file ?: return
        runCatching {
            target.appendText(System.currentTimeMillis().toString() + " " + message + "\n")
        }
    }
}
