package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.di.ServiceLocator
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class DadaUiState(
    val qrContent: String? = null,
    val code: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    val secondsLeft: Int = DadaViewModel.REFRESH_SECONDS,
    val updatedAt: Long = 0L,
)

/**
 * 达达码 MVVM：进页面自动拉取，之后每 60s 自动刷新（失败 5s 后重试），支持手动刷新。
 */
class DadaViewModel : ViewModel() {

    private val dadaRepository = ServiceLocator.dadaRepository
    private val fetchMutex = Mutex()

    private val _uiState = MutableStateFlow(DadaUiState())
    val uiState: StateFlow<DadaUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch { pollingLoop() }
    }

    fun refresh() {
        viewModelScope.launch { loadOnce() }
    }

    private suspend fun pollingLoop() {
        loadOnce()
        while (viewModelScope.isActive) {
            val state = _uiState.value
            if (state.qrContent == null) {
                delay(ERROR_RETRY_SECONDS * 1000L)
                loadOnce()
                continue
            }
            delay(1_000L)
            val current = _uiState.value
            val elapsed = (System.currentTimeMillis() - current.updatedAt).coerceAtLeast(0L)
            val left = (REFRESH_SECONDS - elapsed / 1_000L).coerceAtLeast(0L).toInt()
            _uiState.update {
                if (left == 0 && it.updatedAt == current.updatedAt) {
                    it.copy(secondsLeft = 0, qrContent = null, code = "")
                } else if (it.updatedAt == current.updatedAt) {
                    it.copy(secondsLeft = left)
                } else {
                    it
                }
            }
            if (left == 0) loadOnce()
        }
    }

    private suspend fun loadOnce() = fetchMutex.withLock {
        _uiState.update { it.copy(loading = true, error = null) }
        runCatching { dadaRepository.fetch() }
            .onSuccess { code ->
                _uiState.update {
                    it.copy(
                        loading = false,
                        error = null,
                        qrContent = code.qrcode,
                        code = code.code,
                        secondsLeft = REFRESH_SECONDS,
                        updatedAt = System.currentTimeMillis(),
                    )
                }
            }
            .onFailure { e ->
                if (e is CancellationException) throw e
                _uiState.update {
                    it.copy(
                        loading = false,
                        qrContent = null,
                        code = "",
                        secondsLeft = 0,
                        error = com.sh1roko.sdjupocket.data.repository.ErrorMessages.friendly(e)
                            ?: "达达码获取失败",
                    )
                }
            }
    }

    companion object {
        const val REFRESH_SECONDS = 60
        const val ERROR_RETRY_SECONDS = 5
    }
}
