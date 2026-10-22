package com.sh1roko.sdjupocket.data.remote.elec

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * 模块广播 -> UI 的进程内信号：收到新 token / 心跳时通知电费页刷新。
 */
object ElecCredentialBus {

    private val _events = MutableSharedFlow<Long>(extraBufferCapacity = 8)
    val events: SharedFlow<Long> = _events

    fun notifyUpdated() {
        _events.tryEmit(System.currentTimeMillis())
    }
}
