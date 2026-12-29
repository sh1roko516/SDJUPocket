package com.sh1roko.sdjupocket.ui.viewmodel

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.EpayTransaction
import com.sh1roko.sdjupocket.data.remote.elec.CodeNotice
import com.sh1roko.sdjupocket.data.repository.CardReceiptMonitor
import com.sh1roko.sdjupocket.data.repository.DadaSource
import com.sh1roko.sdjupocket.data.repository.ErrorMessages
import com.sh1roko.sdjupocket.data.repository.PaymentCode
import com.sh1roko.sdjupocket.data.session.AccountOperation
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.Builtin
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal data class DadaUiState(
    val qrContent: String? = null,
    val miniProgram: Boolean = false,
    val processing: Boolean = false,
    val pendingConfirmation: Boolean = false,
    val payment: CodeNotice.Result? = null,
    val balance: Double? = null,
    val cachedDate: String? = null,
    val staleBalance: Boolean = false,
    val receipts: List<EpayTransaction> = emptyList(),
    val receiptUnavailable: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    val secondsLeft: Int = DadaViewModel.REFRESH_SECONDS,
) {
    val hasDialog get() = pendingConfirmation || payment != null || receipts.isNotEmpty()

    fun withCachedBalance(cache: BalanceSnapshot): DadaUiState =
        if (balance != null) this else copy(balance = cache.balance, cachedDate = cache.date, staleBalance = true)
}

// A stale composition can run while the module is being removed. Do not admit it again on resume.
internal fun paymentOperation(): AccountOperation? = try {
    AccountOperation(ServiceLocator.sessionStore.accounts, ServiceLocator.modules, Builtin.Payment)
} catch (_: CancellationException) {
    null
}

class DadaViewModel internal constructor(private val source: (AccountOperation) -> DadaSource) : ViewModel() {
    constructor() : this(ServiceLocator::dadaRepository)

    private val operation = paymentOperation()

    private val _uiState = MutableStateFlow(DadaUiState())
    internal val uiState = _uiState.asStateFlow()
    private var active: DadaSource? = null
    private var cycle: Job? = null
    private var balanceJob: Job? = null
    private var cacheJob: Job? = null
    private var renewalJob: Job? = null
    private var monitor: CardReceiptMonitor? = null
    private var receiptsEnabled = false

    private val retirement = ServiceLocator.modules.watch(Builtin.Payment) {
        viewModelScope.launch { stopPolling() }
    }

    internal fun current(): Boolean {
        val payment = operation ?: return false
        return try {
            payment.check(EmptyCoroutineContext)
            true
        } catch (_: CancellationException) {
            false
        }
    }

    private suspend fun checkActive() {
        val payment = operation ?: throw CancellationException("达达码已停用")
        payment.check(currentCoroutineContext())
    }

    fun startPolling(receipts: Boolean) {
        val payment = operation ?: return
        if (active != null || !current()) return
        val repo = source(payment)
        active = repo
        receiptsEnabled = receipts
        cacheJob = viewModelScope.launch {
            val cache = optional { repo.cachedBalance() } ?: return@launch
            _uiState.update { it.withCachedBalance(cache) }
        }
        // An expired mini program login renews in parallel. Never delay the portal code for it.
        renewalJob = viewModelScope.launch { optional { repo.renewIfNeeded() } }
        refresh()
    }

    fun stopPolling() {
        active = null
        cycle?.cancel()
        balanceJob?.cancel()
        cacheJob?.cancel()
        renewalJob?.cancel()
        monitor = null
        _uiState.value = DadaUiState()
    }

    override fun onCleared() {
        retirement.close()
        stopPolling()
    }

    private fun refreshBalance(repo: DadaSource) {
        balanceJob?.cancel()
        balanceJob = viewModelScope.launch {
            val amount = optional { repo.balance() }
            if (amount != null) {
                _uiState.update { it.copy(balance = amount, cachedDate = null, staleBalance = false) }
            } else {
                // The independent initial read may still complete. Never issue a duplicate cache query.
                _uiState.update { it.copy(staleBalance = true) }
            }
        }
    }

    internal fun dismissReceipt(expected: DadaUiState) {
        if (!current() || _uiState.value !== expected || !expected.hasDialog) return
        _uiState.update { it.copy(receipts = it.receipts.drop(1), payment = null, pendingConfirmation = false) }
        if (!_uiState.value.hasDialog) refresh()
    }

    fun refresh() {
        val repo = active ?: return
        val state = _uiState.value
        if (!current() || state.loading || state.processing || state.hasDialog) return
        cycle?.cancel()
        cycle = viewModelScope.launch {
            var retryBalanceAt = 0L
            while (isActive) {
                checkActive()
                _uiState.update { it.copy(loading = true, qrContent = null, processing = false,
                    error = null, receiptUnavailable = false) }
                val code = try {
                    repo.fetch().also { checkActive() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    checkActive()
                    _uiState.update { it.copy(loading = false, error = ErrorMessages.friendly(e) ?: "达达码获取失败") }
                    if ((_uiState.value.balance == null || _uiState.value.staleBalance) &&
                        balanceJob?.isActive != true && SystemClock.elapsedRealtime() >= retryBalanceAt) {
                        // Keep code retries responsive, but retry a failed balance once per code lifetime.
                        retryBalanceAt = SystemClock.elapsedRealtime() + REFRESH_SECONDS * 1000L
                        refreshBalance(repo)
                    }
                    delay(5_000L)
                    continue
                }

                balanceJob?.cancel()
                _uiState.update { state ->
                    state.copy(loading = false, qrContent = code.content, miniProgram = code.query != null,
                        secondsLeft = REFRESH_SECONDS, balance = code.balance ?: state.balance,
                        cachedDate = if (code.balance == null) state.cachedDate else null,
                        staleBalance = code.balance == null && state.staleBalance)
                }
                if (code.balance == null) refreshBalance(repo)
                if (code.query != null) monitor = null
                val deadline = SystemClock.elapsedRealtime() + REFRESH_SECONDS * 1000L
                val watcher = if (receiptsEnabled) launch { watch(repo, code) } else null
                while (isActive && !_uiState.value.hasDialog) {
                    checkActive()
                    val remaining = deadline - SystemClock.elapsedRealtime()
                    if (remaining <= 0 && !_uiState.value.processing) break
                    _uiState.update { it.copy(secondsLeft = ((remaining + 999) / 1000).toInt().coerceAtLeast(0)) }
                    delay(1000L)
                }
                watcher?.cancel()
                if (_uiState.value.hasDialog) return@launch
            }
        }
    }

    private suspend fun watch(repo: DadaSource, code: PaymentCode) {
        val query = code.query
        val interval = if (query != null) 1_000L else 5_000L
        var wait = interval
        var processingSince: Long? = null
        if (query == null && monitor == null) monitor = CardReceiptMonitor(System.currentTimeMillis())
        while (currentCoroutineContext().isActive) {
            try {
                if (query != null) {
                    val notice = query()
                    checkActive()
                    when (notice) {
                        CodeNotice.Waiting -> Unit
                        CodeNotice.Processing -> {
                            if (processingSince == null) processingSince = SystemClock.elapsedRealtime()
                            _uiState.update { it.copy(processing = true, qrContent = null) }
                        }
                        is CodeNotice.Result -> {
                            _uiState.update { it.copy(payment = notice, qrContent = null, processing = false,
                                receiptUnavailable = false) }
                            refreshBalance(repo)
                            return
                        }
                    }
                } else {
                    val rows = repo.recent()
                    checkActive()
                    val added = requireNotNull(monitor).accept(rows, System.currentTimeMillis())
                    if (added.isNotEmpty()) {
                        _uiState.update { it.copy(receipts = added, qrContent = null, receiptUnavailable = false) }
                        refreshBalance(repo)
                        return
                    }
                }
                _uiState.update { it.copy(receiptUnavailable = false) }
                wait = interval
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                checkActive()
                _uiState.update { it.copy(receiptUnavailable = true) }
                wait = (wait * 2).coerceAtMost(20_000L)
            }
            if (processingSince != null && SystemClock.elapsedRealtime() - processingSince > 10_000L) {
                _uiState.update { it.copy(processing = false, pendingConfirmation = true, receiptUnavailable = false) }
                return
            }
            delay(if (processingSince != null) interval else wait)
        }
    }

    private suspend fun <T> optional(action: suspend () -> T): T? = try {
        action().also { checkActive() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        checkActive()
        null
    }

    companion object {
        const val REFRESH_SECONDS = 60
    }
}
