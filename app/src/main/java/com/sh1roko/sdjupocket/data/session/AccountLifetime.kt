package com.sh1roko.sdjupocket.data.session

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Single writer in the main process. Only the final, synchronous publication runs inside commit. */
internal class AccountLifetime(private val monitor: Any = Any()) {
    private fun newScope() = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tasks = newScope()

    private val changes = MutableStateFlow(0L)
    val generations = changes.asStateFlow()

    @Volatile var generation = 0L
        private set

    fun check(expected: Long) {
        if (generation != expected) throw CancellationException("校园账号已切换")
    }

    fun <T> commit(expected: Long, publish: () -> T): T = synchronized(monitor) {
        check(expected)
        publish()
    }

    fun scope(expected: Long) = commit(expected) { tasks }

    /** Revoke old writes before cancelling work. Never invoke cancellation handlers under the lock. */
    fun rotate(expected: Long, replaceIdentity: () -> Unit): Long {
        var previous: CoroutineScope? = null
        try {
            synchronized(monitor) {
                check(expected)
                previous = tasks
                try {
                    replaceIdentity()
                } finally {
                    tasks = newScope()
                    generation++
                }
            }
        } finally {
            // A collector can resume inline. Notify outside the publication lock, and never
            // replay an older generation if another rotation completed in the meantime.
            previous?.let { old ->
                changes.update { maxOf(it, generation) }
                old.cancel()
            }
        }
        return expected + 1
    }
}

/** Keep cleanup independent. The caller owns the non-cancellable logout boundary. */
internal suspend fun cleanAccount(vararg steps: suspend () -> Unit): Boolean {
    var complete = true
    for (step in steps) {
        try {
            step()
        } catch (_: Exception) {
            complete = false
        }
    }
    return complete
}
