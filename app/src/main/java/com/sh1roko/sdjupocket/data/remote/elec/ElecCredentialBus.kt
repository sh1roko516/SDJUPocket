package com.sh1roko.sdjupocket.data.remote.elec

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update

/**
 * 模块广播 -> UI 的进程内信号：收到新 token / 心跳时通知电费页刷新。
 */
object ElecCredentialBus {

    private val changes = MutableStateFlow(0L)
    internal val revision = changes.asStateFlow()
    val events = revision.drop(1)

    fun notifyUpdated() {
        changes.update { it + 1 }
    }
}
