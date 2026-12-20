package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.DadaCode
import com.sh1roko.sdjupocket.data.model.EpayTransaction
import com.sh1roko.sdjupocket.data.remote.mportal.MportalClient
import com.sh1roko.sdjupocket.data.session.SessionManager
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.remote.epay.EpayClient
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal interface DadaSource {
    suspend fun fetch(): DadaCode
    suspend fun balance(): Double
    suspend fun recent(): List<EpayTransaction>
}

/** 达达码：mportal 会话过期时自动静默续期再取码 */
internal class DadaRepository(
    private val mportalClient: MportalClient,
    private val sessionManager: SessionManager,
    private val session: SessionStore,
    private val epay: () -> EpayClient,
) : DadaSource {
    private val owner = session.loginName
    private val generation = session.generation

    override suspend fun fetch(): DadaCode = request(SessionManager.Scope.MPORTAL) { mportalClient.fetchDadaCode() }

    override suspend fun balance() = request(SessionManager.Scope.EPAY) { epay().fetchBalance().balance }

    override suspend fun recent() = request(SessionManager.Scope.EPAY) { epay().fetchTransactionPage(1) }

    private suspend fun <T> request(scope: SessionManager.Scope, block: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            checkOwner()
            sessionManager.run(scope) {
                checkOwner()
                if (scope == SessionManager.Scope.EPAY) check(sessionManager.isValid(scope))
                block().also { checkOwner() }
            }
        }

    private suspend fun checkOwner() {
        currentCoroutineContext().ensureActive()
        check(owner.isNotBlank() && owner == session.loginName && generation == session.generation) { "登录账号已更改" }
    }
}
