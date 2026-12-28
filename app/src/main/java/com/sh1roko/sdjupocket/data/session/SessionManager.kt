package com.sh1roko.sdjupocket.data.session

import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.model.AuthExpiredException
import com.sh1roko.sdjupocket.data.model.CasException
import com.sh1roko.sdjupocket.data.model.DataSourceUnavailableException
import com.sh1roko.sdjupocket.data.model.EpayException
import com.sh1roko.sdjupocket.data.model.MportalException
import com.sh1roko.sdjupocket.data.model.MportalUser
import com.sh1roko.sdjupocket.data.model.ScheduleAuthExpiredException
import com.sh1roko.sdjupocket.data.remote.buildHttpClient
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import com.sh1roko.sdjupocket.data.remote.epay.EpaySession
import com.sh1roko.sdjupocket.data.remote.mportal.MportalClient
import com.sh1roko.sdjupocket.data.remote.mportal.PersistentCookieJar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** The three services have different credentials and expiries. Never call a business repository here. */
class SessionManager(
    private val credentials: CredentialStore,
    private val sessionStore: SessionStore,
    private val cookieJar: PersistentCookieJar,
    private val jwgl: JwglSession,
    private val epay: () -> EpaySession,
) {
    enum class Scope { MPORTAL, JWGL, EPAY }

    private val accounts = sessionStore.accounts
    private val renewals = Renewals(accounts)

    fun isValid(scope: Scope): Boolean = when (scope) {
        Scope.MPORTAL -> sessionStore.isLoggedIn
        Scope.JWGL -> jwgl.valid()
        Scope.EPAY -> epay().isReady()
    }

    /** Cookies from timed-out, failed or superseded login attempts are never published. */
    internal suspend fun authenticate(username: String, password: String): Pair<MportalUser, PersistentCookieJar> =
        timedLogin {
            val temporary = PersistentCookieJar()
            val http = buildHttpClient(temporary)
            // OkHttp execute() is blocking. Cancel only this attempt's dispatcher on timeout.
            suspendCancellableCoroutine { pending ->
                pending.invokeOnCancellation { http.dispatcher.cancelAll() }
                pending.resumeWith(runCatching {
                    val ticket = CasClient(http).login(username, password, MportalClient.CAS_SERVICE)
                    pending.context.ensureActive()
                    val portal = MportalClient(http)
                    portal.exchangeTicket(ticket.ticket)
                    pending.context.ensureActive()
                    val user = portal.getUser()
                    pending.context.ensureActive()
                    if (!temporary.hasCookies()) throw AuthExpiredException("校园登录未建立会话")
                    user to temporary
                })
            }
        }

    /** A waiter may be cancelled without cancelling another page's renewal. Retry an expired request once. */
    suspend fun <T> run(scope: Scope, generation: Long = sessionStore.generation, block: suspend () -> T): T {
        ensure(scope, generation)
        return renewals.execute(scope, generation, ::isAuthFailure, { refresh(scope, generation, it) }) {
            request(scope, generation, block)
        }
    }

    private suspend fun <T> request(scope: Scope, generation: Long, block: suspend () -> T): T {
        val context = accounts.commit(generation) {
            if (sessionStore.loginName.isBlank()) throw AuthExpiredException("请先登录校园账号")
            val portal = cookieJar.requestContext(cookieJar.currentGeneration())
            if (scope == Scope.EPAY) portal + epay().requestContext() else portal
        }
        return withContext(context) {
            accounts.check(generation)
            block().also { accounts.check(generation) }
        }
    }

    suspend fun ensure(scope: Scope, generation: Long = sessionStore.generation) {
        accounts.check(generation)
        if (!isValid(scope)) refresh(scope, generation, null)
    }

    internal fun warmUp(generation: Long, needed: (Scope) -> Boolean) {
        val tasks = accounts.scope(generation)
        for (scope in listOf(Scope.JWGL, Scope.EPAY)) {
            if (!needed(scope)) continue
            tasks.launch {
                try {
                    // Dispatch can race a module change. Keep in-flight renewals shared with real requests.
                    if (needed(scope)) ensure(scope, generation)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // An unavailable secondary service must not delay or invalidate campus login.
                }
            }
        }
    }

    private suspend fun refresh(scope: Scope, generation: Long, revision: Long?) {
        renewals.refresh(scope, generation, revision, { isValid(scope) }) {
            val saved = credentials.load()?.takeIf { it.first == sessionStore.username }
                ?: throw AuthExpiredException("需要重新登录")
            try {
                request(scope, generation) {
                    val (username, password) = saved
                    when (scope) {
                        Scope.MPORTAL -> {
                            val (user, temporary) = authenticate(username, password)
                            accounts.commit(generation) {
                                val owner = user.loginName.ifBlank { username }
                                if (owner != sessionStore.loginName) throw AuthExpiredException("请重新登录校园账号")
                                cookieJar.replaceFrom(temporary)
                                sessionStore.saveSession(username, owner, user.userName)
                            }
                        }
                        Scope.JWGL -> jwgl.refresh(username, password, generation)
                        Scope.EPAY -> epay().warmUp(username, password).getOrThrow()
                    }
                }
            } catch (_: CasException) {
                throw AuthExpiredException("统一认证失败，请重新登录")
            }
        }
    }

    private fun isAuthFailure(error: Throwable): Boolean = when (error) {
        is AuthExpiredException, is ScheduleAuthExpiredException, is CasException, is MportalException -> true
        is EpayException, is DataSourceUnavailableException -> error.message?.let { text ->
            text.contains("过期") || text.contains("会话") || text.contains("重新登录")
        } == true
        else -> false
    }
}
