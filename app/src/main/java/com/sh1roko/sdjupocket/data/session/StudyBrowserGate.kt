package com.sh1roko.sdjupocket.data.session

import java.util.concurrent.atomic.AtomicReference

/** The default WebView profile has only one cookie jar, even in multi-window mode. */
internal class StudyBrowserGate {
    private val holder = AtomicReference<Any?>(null)
    fun acquire(token: Any) = holder.compareAndSet(null, token)
    fun owns(token: Any) = holder.get() === token
    fun release(token: Any) { holder.compareAndSet(token, null) }

    /** Keep another window from touching the profile until Android calls back. */
    fun clear(token: Any, clearCookies: (done: () -> Unit) -> Unit) {
        val cleanup = Any()
        if (!holder.compareAndSet(token, cleanup)) return
        try {
            clearCookies { release(cleanup) }
        } catch (_: Exception) {
            release(cleanup)
        }
    }
}
