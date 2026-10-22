package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.repository.CardRepository
import com.sh1roko.sdjupocket.di.ServiceLocator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CardUiState(
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val data: CardRepository.CardData = CardRepository.CardData(),
    val error: String? = null,
)

/** 校园卡 MVVM：余额 + 周/月/年/累计消费 + 常消费商户。 */
class CardViewModel : ViewModel() {

    private val repository = ServiceLocator.cardRepository

    private val _uiState = MutableStateFlow(CardUiState())
    val uiState: StateFlow<CardUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load(force: Boolean = false) {
        if (_uiState.value.loading) return
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, refreshing = force, error = null) }
            runCatching { repository.load(force) }
                .onSuccess { data ->
                    _uiState.update { it.copy(loading = false, refreshing = false, data = data) }
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            loading = false,
                            refreshing = false,
                            error = com.sh1roko.sdjupocket.data.repository.ErrorMessages.friendly(error)
                                ?: "加载失败",
                        )
                    }
                }
        }
    }

    /** 调试：注入示例数据后重新加载 */
    fun seedSampleData() {
        viewModelScope.launch {
            runCatching { repository.seedSampleData() }
            load(force = true)
        }
    }
}
