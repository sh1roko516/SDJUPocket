package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.local.ElecTokenStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.EpayTransaction
import com.sh1roko.sdjupocket.data.remote.elec.CodeNotice
import com.sh1roko.sdjupocket.data.remote.elec.ElecWxClient
import com.sh1roko.sdjupocket.data.remote.epay.EpayClient
import com.sh1roko.sdjupocket.data.remote.mportal.MportalClient
import com.sh1roko.sdjupocket.data.session.AccountOperation
import com.sh1roko.sdjupocket.data.session.SessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

/** Only a mini program code carries a notification query, bound to its exact code and login. */
internal class PaymentCode(
    val content: String,
    val balance: Double? = null,
    val query: (suspend () -> CodeNotice)? = null,
)

internal interface DadaSource {
    suspend fun fetch(): PaymentCode
    suspend fun balance(): Double
    suspend fun recent(): List<EpayTransaction>
    suspend fun cachedBalance(): BalanceSnapshot? = null
    suspend fun renewIfNeeded() {}
}

internal class DadaRepository(
    private val mportalClient: MportalClient,
    private val sessionManager: SessionManager,
    private val session: SessionStore,
    private val epay: () -> EpayClient,
    private val tokens: ElecTokenStore,
    private val mini: ElecWxClient,
    private val database: () -> AppDatabase,
    private val operation: AccountOperation,
    private val renew: suspend (String, Long) -> Unit,
) : DadaSource {
    private val owner = session.loginName
    private val generation = operation.generation

    override suspend fun renewIfNeeded() = withContext(Dispatchers.IO) {
        checkOwner()
        if (tokens.authorizedAccount == owner && tokens.authorizedToken(owner) == null) {
            checkOwner()
            renew(owner, generation)
        }
    }

    override suspend fun fetch(): PaymentCode = withContext(Dispatchers.IO) {
        checkOwner()
        var amount: Double? = null
        val token = tokens.authorizedToken(owner)
        checkOwner()
        if (token != null) {
            try {
                amount = mini.cardBalance(token, owner)
                checkToken(token)
                val code = mini.paymentCode(token)
                checkToken(token)
                return@withContext PaymentCode(code, amount) {
                    withContext(Dispatchers.IO) {
                        checkToken(token)
                        mini.paymentNotice(token, code).also { checkToken(token) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A missing or incompatible mini program must not block portal payment.
                checkOwner()
            }
        }
        request(SessionManager.Scope.MPORTAL) {
            val code = mportalClient.fetchDadaCode().qrcode
            val balance = amount?.takeIf { token != null && tokens.authorizedToken(owner) == token }
            PaymentCode(code, balance)
        }
    }

    override suspend fun balance(): Double = withContext(Dispatchers.IO) {
        checkOwner()
        val token = tokens.authorizedToken(owner)
        checkOwner()
        if (token != null) {
            try {
                return@withContext mini.cardBalance(token, owner).also { checkToken(token) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                checkOwner()
            }
        }
        request(SessionManager.Scope.EPAY) { epay().fetchBalance().balance }
    }

    override suspend fun cachedBalance() = withContext(Dispatchers.IO) {
        checkOwner()
        val db = database()
        db.findAccount(owner)?.let { db.latestBalanceSnapshot(it.id) }.also { checkOwner() }
    }

    override suspend fun recent() = request(SessionManager.Scope.EPAY) { epay().fetchTransactionPage(1) }

    private suspend fun <T> request(scope: SessionManager.Scope, block: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            checkOwner()
            sessionManager.run(scope, generation) {
                checkOwner()
                if (scope == SessionManager.Scope.EPAY) check(sessionManager.isValid(scope))
                block().also { checkOwner() }
            }
        }

    private suspend fun checkToken(token: String) {
        checkOwner()
        check(tokens.authorizedToken(owner) == token) { "一卡通会话已更改" }
    }

    private suspend fun checkOwner() {
        operation.check(currentCoroutineContext())
        check(owner.isNotBlank() && owner == session.loginName && generation == session.generation) { "登录账号已更改" }
    }
}
