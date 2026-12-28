package com.sh1roko.sdjupocket.data.session

import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException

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

/**
 * Account management is a host page and stays available when study queries are paused.
 * A change of activation still invalidates the previous page's sign-in callbacks.
 */
internal class StudyAccountAccess(
    private val accounts: AccountLifetime,
    private val modules: ModuleStore,
    private val generation: Long,
) {
    private val activation = modules.current.activation(Builtin.Study)

    fun current() = generation == accounts.generation && modules.current.activation(Builtin.Study) === activation

    fun commit(publish: () -> Boolean): Boolean = try {
        accounts.commit(generation) {
            modules.withSnapshot { current() && publish() }
        }
    } catch (_: CancellationException) {
        false
    }
}
