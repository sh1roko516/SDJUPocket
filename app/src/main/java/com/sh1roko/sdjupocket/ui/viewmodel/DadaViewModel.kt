package com.sh1roko.sdjupocket.ui.viewmodel

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.model.EpayTransaction
import com.sh1roko.sdjupocket.data.repository.CardReceiptMonitor
import com.sh1roko.sdjupocket.data.repository.DadaSource
import com.sh1roko.sdjupocket.di.ServiceLocator
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class DadaUiState(
    val qrContent: String? = null,
    val balance: Double? = null,
    val staleBalance: Boolean = false,
    val receipts: List<EpayTransaction> = emptyList(),
    val receiptUnavailable: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    val secondsLeft: Int = DadaViewModel.REFRESH_SECONDS,
    val updatedAt: Long = 0L,
)

/**
 * 达达码 MVVM：进页面自动拉取，之后每 60s 自动刷新（失败 5s 后重试），支持手动刷新。
 */
class DadaViewModel internal constructor(private val source: () -> DadaSource) : ViewModel() {
    constructor() : this(ServiceLocator::dadaRepository)

    private lateinit var dadaRepository: DadaSource
    private val fetchMutex = Mutex()

    private val _uiState = MutableStateFlow(DadaUiState())
    val uiState: StateFlow<DadaUiState> = _uiState.asStateFlow()

    private var pollingJob: Job? = null
    private var refreshJob: Job? = null

    private var balanceJob: Job? = null

    fun startPolling(receipts: Boolean) {
        if (pollingJob?.isActive == true) return
        dadaRepository = source()
        pollingJob = viewModelScope.launch {
            if (receipts) launch { watchReceipts() }
            pollingLoop()
        }
    }

    private fun refreshBalance() {
        balanceJob?.cancel()
        balanceJob = viewModelScope.launch {
            try {
                val amount = dadaRepository.balance()
                currentCoroutineContext().ensureActive()
                _uiState.update { it.copy(balance = amount, staleBalance = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                _uiState.update { it.copy(staleBalance = true) }
            }
        }
    }

    private suspend fun watchReceipts() {
        uiState.first { it.qrContent != null }
        val monitor = CardReceiptMonitor(System.currentTimeMillis())
        var interval = RECEIPT_INTERVAL
        while (currentCoroutineContext().isActive) {
            uiState.first { it.qrContent != null && it.receipts.isEmpty() }
            try {
                val rows = dadaRepository.recent()
                currentCoroutineContext().ensureActive()
                val added = monitor.accept(rows, System.currentTimeMillis())
                _uiState.update { it.copy(receipts = it.receipts + added, receiptUnavailable = false) }
                if (added.isNotEmpty()) refreshBalance()
                interval = RECEIPT_INTERVAL
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                _uiState.update { it.copy(receiptUnavailable = true) }
                interval = (interval * 2).coerceAtMost(60_000L)
            }
            delay(interval)
        }
    }

    fun dismissReceipt() {
        if (_uiState.value.receipts.isEmpty()) return
        _uiState.update { it.copy(receipts = it.receipts.drop(1), qrContent = null) }
        if (_uiState.value.receipts.isEmpty()) refresh()
    }

    fun stopPolling() {
        balanceJob?.cancel()
        balanceJob = null
        pollingJob?.cancel()
        pollingJob = null
        refreshJob?.cancel()
        refreshJob = null
        _uiState.value = DadaUiState()
    }

    fun refresh() {
        if (_uiState.value.loading || pollingJob?.isActive != true || _uiState.value.receipts.isNotEmpty()) return
        refreshJob = viewModelScope.launch { loadOnce() }
    }

    private suspend fun pollingLoop() {
        loadOnce()
        while (currentCoroutineContext().isActive) {
            val state = _uiState.value
            if (state.receipts.isNotEmpty() || state.loading) {
                delay(500)
                continue
            }
            if (state.qrContent == null) {
                delay(ERROR_RETRY_SECONDS * 1000L)
                if (_uiState.value.qrContent == null && !_uiState.value.loading) loadOnce(retry = true)
                continue
            }
            delay(1_000L)
            val current = _uiState.value
            val elapsed = (SystemClock.elapsedRealtime() - current.updatedAt).coerceAtLeast(0L)
            val left = (REFRESH_SECONDS - elapsed / 1_000L).coerceAtLeast(0L).toInt()
            _uiState.update {
                if (left == 0 && it.updatedAt == current.updatedAt) {
                    it.copy(secondsLeft = 0, qrContent = null)
                } else if (it.updatedAt == current.updatedAt) {
                    it.copy(secondsLeft = left)
                } else {
                    it
                }
            }
            if (left == 0) loadOnce()
        }
    }

    private suspend fun loadOnce(retry: Boolean = false) = fetchMutex.withLock {
        if (_uiState.value.receipts.isNotEmpty()) return@withLock
        if (!retry) refreshBalance()
        _uiState.update { it.copy(loading = true, error = null) }
        runCatching { dadaRepository.fetch() }
            .onSuccess { code ->
                currentCoroutineContext().ensureActive()
                if (retry) refreshBalance()
                _uiState.update {
                    it.copy(
                        loading = false,
                        error = null,
                        qrContent = code.qrcode,
                        secondsLeft = REFRESH_SECONDS,
                        updatedAt = SystemClock.elapsedRealtime(),
                    )
                }
            }
            .onFailure { e ->
                if (e is CancellationException) throw e
                currentCoroutineContext().ensureActive()
                _uiState.update {
                    it.copy(
                        loading = false,
                        qrContent = null,
                        secondsLeft = 0,
                        error = com.sh1roko.sdjupocket.data.repository.ErrorMessages.friendly(e)
                            ?: "达达码获取失败",
                    )
                }
            }
    }

    companion object {
        private const val RECEIPT_INTERVAL = 5_000L
        const val REFRESH_SECONDS = 60
        const val ERROR_RETRY_SECONDS = 5
    }
}
