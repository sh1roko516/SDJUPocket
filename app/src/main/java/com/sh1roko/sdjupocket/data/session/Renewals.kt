package com.sh1roko.sdjupocket.data.session

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import java.net.SocketTimeoutException

/** One flight per service and login lifetime. A late 401 can reuse a newer successful renewal. */
internal class Renewals(private val accounts: AccountLifetime) {
    private class Flight(val generation: Long) {
        var revision = 0L
        var pending: Deferred<Unit>? = null
    }

    private val flights = mutableMapOf<SessionManager.Scope, Flight>()

    private fun flight(scope: SessionManager.Scope, generation: Long): Flight {
        accounts.check(generation)
        return flights[scope]?.takeIf { it.generation == generation }
            ?: Flight(generation).also { flights[scope] = it }
    }

    suspend fun <T> execute(
        scope: SessionManager.Scope,
        generation: Long,
        expired: (Exception) -> Boolean,
        refresh: suspend (Long) -> Unit,
        request: suspend () -> T,
    ): T {
        val before = revision(scope, generation)
        return try {
            request()
        } catch (error: Exception) {
            if (error is CancellationException || !expired(error)) throw error
            accounts.check(generation)
            refresh(before)
            accounts.check(generation)
            request()
        }.also { accounts.check(generation) }
    }

    fun revision(scope: SessionManager.Scope, generation: Long): Long =
        synchronized(flights) { flight(scope, generation).revision }

    suspend fun refresh(
        scope: SessionManager.Scope,
        generation: Long,
        failedRevision: Long?,
        valid: () -> Boolean,
        renew: suspend () -> Unit,
    ) {
        val owner = accounts.scope(generation)
        val work = synchronized(flights) {
            val state = flight(scope, generation)
            if ((failedRevision == null || failedRevision != state.revision) && valid()) return
            state.pending ?: owner.async(start = CoroutineStart.LAZY) {
                renew()
                synchronized(flights) {
                    accounts.check(generation)
                    state.revision += 1
                }
            }.also { request ->
                state.pending = request
                request.invokeOnCompletion {
                    synchronized(flights) {
                        if (state.pending === request) state.pending = null
                    }
                }
            }
        }
        work.await()
        accounts.check(generation)
    }
}

internal suspend fun <T : Any> timedLogin(timeoutMs: Long = 60_000, login: suspend () -> T): T =
    withTimeoutOrNull(timeoutMs) { login() } ?: throw SocketTimeoutException("登录超时，请重试")
