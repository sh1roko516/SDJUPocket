package com.sh1roko.sdjupocket.data.repository

import android.content.Context
import android.webkit.CookieManager
import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.ElecTokenStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.model.AuthExpiredException
import com.sh1roko.sdjupocket.data.model.MportalUser
import com.sh1roko.sdjupocket.data.remote.epay.EpaySession
import com.sh1roko.sdjupocket.data.remote.mportal.MportalClient
import com.sh1roko.sdjupocket.data.remote.mportal.PersistentCookieJar
import com.sh1roko.sdjupocket.data.remote.station.StationProfiles
import com.sh1roko.sdjupocket.data.runtime.ElectricityRenewalScheduler
import com.sh1roko.sdjupocket.data.runtime.ImportedElectricityRuntime
import com.sh1roko.sdjupocket.data.session.JwglSession
import com.sh1roko.sdjupocket.data.session.SessionManager
import com.sh1roko.sdjupocket.data.session.cleanAccount
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class AuthRepository(
    private val mportalClient: MportalClient,
    private val sessionStore: SessionStore,
    private val cookieJar: PersistentCookieJar,
    private val jwgl: JwglSession,
    private val epaySession: () -> EpaySession,
    private val credentialStore: CredentialStore,
    private val sessionManager: SessionManager,
    private val elecTokenStore: ElecTokenStore,
    private val context: Context,
) {
    private val transitions = Mutex()
    val userName: String get() = sessionStore.userName
    val loginName: String get() = sessionStore.loginName
    fun isLoggedIn(): Boolean = sessionStore.isLoggedIn

    suspend fun login(username: String, password: String): MportalUser = withContext(Dispatchers.IO) {
        val expected = sessionStore.generation
        val (user, temporary) = sessionManager.authenticate(username, password)
        val generation = transitions.withLock {
            sessionStore.accounts.check(expected)
            // A stale portal cookie can leave an old identity on the login screen.
            if (loginName.isNotEmpty()) clearAccount()
            currentCoroutineContext().ensureActive()
            sessionStore.accounts.rotate(sessionStore.generation) {
                credentialStore.clear()
                credentialStore.save(username, password)
                cookieJar.replaceFrom(temporary)
                sessionStore.saveSession(username, user.loginName.ifEmpty { username }, user.userName)
            }
        }
        sessionManager.warmUp(generation)
        user
    }

    suspend fun refreshUser(): MportalUser = withContext(Dispatchers.IO) {
        val generation = sessionStore.generation
        val owner = loginName
        sessionManager.run(SessionManager.Scope.MPORTAL, generation) {
            val user = mportalClient.getUser()
            if (user.loginName.isNotEmpty() && user.loginName != owner) throw AuthExpiredException("需要重新登录")
            user
        }
    }

    fun hasSavedCredentials(): Boolean = credentialStore.has()

    suspend fun logout(): Boolean = withContext(Dispatchers.IO + NonCancellable) {
        transitions.withLock { clearAccount() }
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
                        val cookies = CookieManager.getInstance()
                        suspendCancellableCoroutine<Unit> { waiting ->
                            cookies.removeAllCookies { waiting.resume(Unit) }
                        }
                    }
                }
            },
            { withContext(Dispatchers.Main.immediate) { StationProfiles.clearAll() } },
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
