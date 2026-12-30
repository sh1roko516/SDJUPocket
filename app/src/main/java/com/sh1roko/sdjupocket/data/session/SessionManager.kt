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
import com.sh1roko.sdjupocket.data.remote.SchoolCookieScope
import com.sh1roko.sdjupocket.data.remote.buildHttpClient
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import com.sh1roko.sdjupocket.data.remote.epay.EpaySession
import com.sh1roko.sdjupocket.data.remote.mportal.MportalClient
import com.sh1roko.sdjupocket.data.remote.mportal.PersistentCookieJar
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.school.SchoolSources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** Only the SDJU portal and its secondary logins use these credentials. */
internal fun SchoolSources.Visit<*>.checkSdjuSession() {
    check()
    if (source.id != SchoolId.Sdju) throw CancellationException("当前学校不提供这项登录服务")
}

/** The three services have different credentials and expiries. Never call a business repository here. */
class SessionManager internal constructor(
    private val credentials: CredentialStore,
    private val sessionStore: SessionStore,
    private val cookieJar: PersistentCookieJar,
    private val jwgl: JwglSession,
    private val school: () -> SchoolSources.Visit<*>,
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
    internal suspend fun authenticate(
        username: String,
        password: String,
        visit: SchoolSources.Visit<*>,
    ): Pair<MportalUser, PersistentCookieJar> =
        timedLogin {
            visit.checkSdjuSession()
            val temporary = PersistentCookieJar()
            val http = buildHttpClient(temporary)
            // OkHttp execute() is blocking. Cancel only this attempt's dispatcher on timeout.
            suspendCancellableCoroutine { pending ->
                pending.invokeOnCancellation { http.dispatcher.cancelAll() }
                pending.resumeWith(runCatching {
                    val ticket = CasClient(http).login(username, password, MportalClient.CAS_SERVICE)
                    pending.context.ensureActive()
                    visit.check()
                    val portal = MportalClient(http)
                    portal.exchangeTicket(ticket.ticket)
                    pending.context.ensureActive()
                    visit.check()
                    val user = portal.getUser()
                    pending.context.ensureActive()
                    visit.check()
                    if (!temporary.hasCookies()) throw AuthExpiredException("校园登录未建立会话")
                    user to temporary
                })
            }
        }

    /** A waiter may be cancelled without cancelling another page's renewal. Retry an expired request once. */
    suspend fun <T> run(scope: Scope, generation: Long = sessionStore.generation, block: suspend () -> T): T {
        val visit = school()
        ensure(scope, generation, visit)
        return renewals.execute(scope, generation, ::isAuthFailure, { refresh(scope, generation, it, visit) }, visit) {
            request(scope, generation, visit, block)
        }
    }

    private suspend fun <T> request(
        scope: Scope,
        generation: Long,
        visit: SchoolSources.Visit<*>,
        block: suspend () -> T,
    ): T {
        visit.checkSdjuSession()
        val context = accounts.commit(generation) {
            if (sessionStore.loginName.isBlank()) throw AuthExpiredException("请先登录校园账号")
            val portal = cookieJar.requestContext(cookieJar.currentGeneration())
            if (scope == Scope.EPAY) portal + epay().requestContext() else portal
        }
        return withContext(context + SchoolCookieScope.context(visit)) {
            accounts.check(generation)
            visit.check()
            block().also {
                accounts.check(generation)
                visit.check()
            }
        }
    }

    suspend fun ensure(scope: Scope, generation: Long = sessionStore.generation) = ensure(scope, generation, school())

    private suspend fun ensure(scope: Scope, generation: Long, visit: SchoolSources.Visit<*>) {
        accounts.check(generation)
        visit.checkSdjuSession()
        if (!isValid(scope)) refresh(scope, generation, null, visit)
        visit.check()
    }

    internal fun warmUp(generation: Long, visit: SchoolSources.Visit<*>, needed: (Scope) -> Boolean) {
        val tasks = accounts.scope(generation)
        for (scope in listOf(Scope.JWGL, Scope.EPAY)) {
            if (!needed(scope)) continue
            tasks.launch {
                try {
                    // Dispatch can race a module change. Keep in-flight renewals shared with real requests.
                    if (needed(scope)) ensure(scope, generation, visit)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // An unavailable secondary service must not delay or invalidate campus login.
                }
            }
        }
    }

    private suspend fun refresh(scope: Scope, generation: Long, revision: Long?, visit: SchoolSources.Visit<*>) {
        visit.checkSdjuSession()
        renewals.refresh(scope, generation, revision, { isValid(scope) }, visit) {
            visit.check()
            val saved = credentials.load()?.takeIf { it.first == sessionStore.username }
                ?: throw AuthExpiredException("需要重新登录")
            try {
                request(scope, generation, visit) {
                    val (username, password) = saved
                    when (scope) {
                        Scope.MPORTAL -> {
                            val (user, temporary) = authenticate(username, password, visit)
                            accounts.commit(generation) {
                                visit.commit {
                                    val owner = user.loginName.ifBlank { username }
                                    if (owner != sessionStore.loginName) throw AuthExpiredException("请重新登录校园账号")
                                    cookieJar.replaceFrom(temporary)
                                    sessionStore.saveSession(username, owner, user.userName)
                                }
                            }
                        }
                        Scope.JWGL -> jwgl.refresh(username, password, generation, visit)
                        Scope.EPAY -> epay().warmUp(username, password, visit).getOrThrow()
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
