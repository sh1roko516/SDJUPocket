package com.sh1roko.sdjupocket.ui.viewmodel

/** No account identifiers or credentials are exposed to the UI. */
internal data class WeChatAccountInfo(
    val runtimeName: String?,
    val expiresAt: Long?,
) {
    fun status(now: Long): WeChatStatus = when {
        expiresAt != null && expiresAt > now -> WeChatStatus.Connected
        runtimeName == null -> WeChatStatus.NeedsImport
        expiresAt != null -> WeChatStatus.Expired
        else -> WeChatStatus.Ready
    }
}

internal enum class WeChatStatus { NeedsImport, Ready, Connected, Expired }

internal fun qrSecondsLeft(expiresAt: Long, now: Long): Long =
    if (expiresAt <= now) 0L else (expiresAt - now - 1) / 1000 + 1
