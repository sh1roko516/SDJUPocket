package com.sh1roko.sdjupocket.data.runtime

import com.sh1roko.sdjupocket.data.session.AccountOperation
import com.sh1roko.sdjupocket.data.local.ElecTokenStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.remote.elec.ElecWxClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Shared by the job, payment and electricity screens. No database, epay or schedule dependencies. */
internal class ElectricityTokenRenewal(
    private val sessionStore: SessionStore,
    private val tokenStore: ElecTokenStore,
    private val wxClient: ElecWxClient,
    private val runtimeFactory: () -> ImportedElectricityRuntime,
) {
    private val renewalMutex = Mutex()

    internal suspend fun renewToken(
        account: String,
        sessionGeneration: Long,
        operation: AccountOperation,
        background: Boolean = false,
        stopped: () -> Boolean = { false },
    ) {
        val context = kotlinx.coroutines.currentCoroutineContext()
        if (operation.generation != sessionGeneration) return
        operation.check(context)
        val tokenGeneration = tokenStore.generation()
        fun current(): Boolean {
            operation.check(context)
            return !stopped() && sessionStore.generation == sessionGeneration &&
                sessionStore.loginName == account && tokenStore.generation() == tokenGeneration
        }

        renewalMutex.withLock {
            if (!current()) return
            val expiry = tokenStore.authorizedExpiresAt(account) ?: return
            val now = System.currentTimeMillis()
            if (!background && expiry > now) return
            // Never queue a data refresh behind an interactive QR challenge.
            if (!ImportedElectricityRuntime.operations.tryLock()) return
            try {
                runtimeFactory().use { runtime ->
                    if (!current() || runtime.initialize() !is RuntimeResult.Success || !current()) return
                    val success = RenewalPolicy.renewIfCurrent(
                        current = ::current,
                        refreshToken = RenewalPolicy.needsTokenRefresh(expiry, now),
                        sweep = runtime::renewSession,
                    ) {
                        val code = (runtime.requestCode() as? RuntimeResult.Success)?.value
                            ?: return@renewIfCurrent false
                        if (!current()) return@renewIfCurrent false
                        val auth = wxClient.exchangeCode(code)
                        current() && wxClient.accountStudentNo(auth.token) == account && current() &&
                            operation.commit(context) {
                                current() && tokenStore.saveAuthorizedToken(auth.token, auth.expiresAtMillis, account, tokenGeneration)
                            }
                    }
                    if (background && success) operation.commit(context) {
                        if (current()) tokenStore.markRuntimeRenewed(tokenGeneration)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // 保持缓存和备用来源可用，用户可在配置页重新登录。
            } finally {
                ImportedElectricityRuntime.operations.unlock()
            }
        }
    }
}
