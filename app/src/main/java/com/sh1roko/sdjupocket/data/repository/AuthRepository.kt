package com.sh1roko.sdjupocket.data.repository

import android.content.Context
import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.ElecTokenStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.model.AuthExpiredException
import com.sh1roko.sdjupocket.data.model.MportalUser
import com.sh1roko.sdjupocket.data.remote.defaultCookiesOrNull
import com.sh1roko.sdjupocket.data.remote.epay.EpaySession
import com.sh1roko.sdjupocket.data.remote.mportal.MportalClient
import com.sh1roko.sdjupocket.data.remote.mportal.PersistentCookieJar
import com.sh1roko.sdjupocket.data.remote.seat.BookingProfiles
import com.sh1roko.sdjupocket.data.remote.station.StationProfiles
import com.sh1roko.sdjupocket.data.runtime.ElectricityRenewalScheduler
import com.sh1roko.sdjupocket.data.runtime.ImportedElectricityRuntime
import com.sh1roko.sdjupocket.data.session.JwglSession
import com.sh1roko.sdjupocket.data.session.SessionManager
import com.sh1roko.sdjupocket.data.session.checkSdjuSession
import com.sh1roko.sdjupocket.data.session.cleanAccount
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.school.SchoolSources
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Only prefetch for a consumer that stayed enabled since this login. On-demand requests are unaffected. */
internal fun ModuleSnapshot.needsWarmUp(scope: SessionManager.Scope, current: ModuleSnapshot): Boolean {
    fun active(module: Builtin) = enabled(module) && activation(module) === current.activation(module)
    return when (scope) {
        SessionManager.Scope.MPORTAL -> false // Campus login already established this session.
        SessionManager.Scope.JWGL -> false // Only an online school source can request this session.
        SessionManager.Scope.EPAY -> active(Builtin.Card) || active(Builtin.Electricity)
    }
}

class AuthRepository internal constructor(
    private val mportalClient: MportalClient,
    private val sessionStore: SessionStore,
    private val cookieJar: PersistentCookieJar,
    private val jwgl: JwglSession,
    private val epaySession: () -> EpaySession,
    private val credentialStore: CredentialStore,
    private val sessionManager: SessionManager,
    private val moduleStore: () -> ModuleStore,
    private val elecTokenStore: ElecTokenStore,
    private val context: Context,
) {
    private val transitions = Mutex()
    val userName: String get() = sessionStore.userName
    val loginName: String get() = sessionStore.loginName
    fun isLoggedIn(): Boolean = sessionStore.isLoggedIn

    private fun checkPortal(visit: SchoolSources.Visit<*>) {
        visit.checkSdjuSession()
        check(moduleStore().current.services.portal) { "当前学校暂不支持校园账号登录" }
    }

    /** Return this attempt's generation. Another window could sign out before UI delivery. */
    internal suspend fun login(
        username: String,
        password: String,
        expected: Long,
        visit: SchoolSources.Visit<*>,
    ): Long = withContext(Dispatchers.IO) {
        checkPortal(visit)
        sessionStore.accounts.check(expected)
        check(!isLoggedIn()) { "已有校园账号登录" }
        val (user, temporary) = sessionManager.authenticate(username, password, visit)
        val generation = transitions.withLock {
            checkPortal(visit)
            sessionStore.accounts.check(expected)
            check(!isLoggedIn()) { "已有校园账号登录" }
            // A stale portal cookie can leave an old identity on the login screen.
            if (loginName.isNotEmpty()) clearAccount()
            currentCoroutineContext().ensureActive()
            visit.check()
            sessionStore.accounts.rotate(sessionStore.generation) {
                visit.commit {
                    credentialStore.clear()
                    credentialStore.save(username, password)
                    cookieJar.replaceFrom(temporary)
                    sessionStore.saveSession(username, user.loginName.ifBlank { username }, user.userName)
                }
            }
        }
        val modules = moduleStore()
        val atLogin = modules.current
        sessionManager.warmUp(generation, visit) { scope -> atLogin.needsWarmUp(scope, modules.current) }
        generation
    }

    internal suspend fun refreshUser(generation: Long, visit: SchoolSources.Visit<*>): MportalUser = withContext(Dispatchers.IO) {
        checkPortal(visit)
        sessionStore.accounts.check(generation)
        val owner = loginName
        sessionManager.run(SessionManager.Scope.MPORTAL, generation) {
            visit.check()
            val user = mportalClient.getUser()
            visit.check()
            if (user.loginName.isNotBlank() && user.loginName != owner) throw AuthExpiredException("需要重新登录")
            user
        }
    }

    fun hasSavedCredentials(): Boolean = credentialStore.has()

    suspend fun logout(expected: Long = sessionStore.generation): Boolean =
        withContext(Dispatchers.IO + NonCancellable) {
            transitions.withLock {
                if (expected != sessionStore.generation) return@withLock true
                clearAccount()
            }
        }

    private suspend fun clearAccount(): Boolean = withContext(NonCancellable) {
        cleanAccount(
            {
                try {
                    ImportedElectricityRuntime.invalidateSession(context)
                } catch (error: Exception) {
                    java.io.File(context.noBackupFilesDir, "electricity-runtime-import/active").delete()
                    throw error
                }
            },
            { sessionStore.accounts.rotate(sessionStore.generation) { sessionStore.clearIdentity() } },
            { cookieJar.clear() },
            { credentialStore.clear() },
            { jwgl.clear() },
            { epaySession().clearSession() },
            { elecTokenStore.clear() },
            { ElectricityRenewalScheduler.refresh(context) },
            {
                // The default WebView profile carries the interactive study login.
                withTimeout(3_000) {
                    withContext(Dispatchers.Main.immediate) {
                        val cookies = checkNotNull(defaultCookiesOrNull())
                        suspendCancellableCoroutine<Unit> { waiting ->
                            cookies.removeAllCookies { waiting.resume(Unit) }
                        }
                    }
                }
            },
            { withContext(Dispatchers.Main.immediate) { StationProfiles.clearAll() } },
            { withContext(Dispatchers.Main.immediate) { BookingProfiles.clearAll() } },
            {
                withTimeout(8_000) {
                    ImportedElectricityRuntime.operations.withLock {
                        ImportedElectricityRuntime(context).use { it.clearSession() }
                    }
                }
            },
        )
    }
}
