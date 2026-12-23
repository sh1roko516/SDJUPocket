package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.data.repository.CardRange
import com.sh1roko.sdjupocket.data.repository.CardRepository
import com.sh1roko.sdjupocket.di.ServiceLocator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CardUiState(
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val data: CardRepository.CardData = CardRepository.CardData(),
    val error: String? = null,
    /** 流水的时间范围 */
    val range: CardRange = CardRange.ThisWeek,
    val transactions: CardRepository.TransactionPage = CardRepository.TransactionPage(range = CardRange.ThisWeek),
    /** 「全部」等范围先显示这么多条，滚到底部再继续加载 */
    val visibleRows: Int = ROWS_PER_BATCH,
    val readingTransactions: Boolean = false,
    val transactionError: Boolean = false,
    /** 后台正在补全更早的流水 */
    val backfilling: Boolean = false,
    /** 本机保存的已经是全部历史流水 */
    val historyComplete: Boolean = false,
) {
    val canLoadMore: Boolean
        get() = transactions.hasMore && !loading && !readingTransactions && !transactionError

    companion object {
        const val ROWS_PER_BATCH = 200
    }
}

/** 校园卡 MVVM：余额 + 周/月/年/累计消费 + 常消费商户 + 按时间范围查看流水。 */
class CardViewModel : ViewModel() {

    private val repository = ServiceLocator.cardRepository

    private val _uiState = MutableStateFlow(CardUiState())
    val uiState: StateFlow<CardUiState> = _uiState.asStateFlow()

    private var transactionRequest = 0L

    init {
        load()
        observeHistoryBackfill()
    }

    fun load(force: Boolean = false) {
        if (_uiState.value.loading) return
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, refreshing = force, error = null) }
            runCatching { repository.load(force) }
                .onSuccess { data ->
                    _uiState.update { it.copy(loading = false, refreshing = false, data = data) }
                    reloadTransactions()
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

    fun setRange(range: CardRange) {
        if (_uiState.value.range == range) return
        _uiState.update {
            it.copy(
                range = range,
                transactions = CardRepository.TransactionPage(range),
                readingTransactions = true, transactionError = false,
                visibleRows = CardUiState.ROWS_PER_BATCH,
            )
        }
        viewModelScope.launch { reloadTransactions() }
    }

    /** 流水还没显示完时再显示一批 */
    fun loadMore() {
        val current = _uiState.value
        if (!current.canLoadMore) return
        _uiState.update { it.copy(visibleRows = it.visibleRows + CardUiState.ROWS_PER_BATCH, readingTransactions = true) }
        viewModelScope.launch { reloadTransactions() }
    }

    /** 后台补进更早的流水后，统计和流水列表都只重读本地库 */
    private fun observeHistoryBackfill() {
        viewModelScope.launch {
            repository.historyState.collect { history ->
                _uiState.update { it.copy(backfilling = history.backfilling, historyComplete = history.complete) }
            }
        }
        viewModelScope.launch {
            repository.historyUpdates.drop(1).collect {
                val data = runCatching { repository.localData() }.getOrNull()
                if (data != null && data.available) _uiState.update { it.copy(data = data) }
                reloadTransactions()
            }
        }
    }

    fun retryTransactions() {
        if (_uiState.value.transactionError) viewModelScope.launch { reloadTransactions() }
    }

    private suspend fun reloadTransactions() {
        val request = ++transactionRequest
        _uiState.update { it.copy(readingTransactions = true, transactionError = false) }
        val current = _uiState.value
        val page = runCatching { repository.transactions(current.range, current.visibleRows) }
            .onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (request == transactionRequest) _uiState.update { it.copy(readingTransactions = false, transactionError = true) }
            }.getOrNull() ?: return
        if (request == transactionRequest) _uiState.update { it.copy(transactions = page, readingTransactions = false) }
    }

    /** 调试：注入示例数据后重新加载 */
    fun seedSampleData() {
        viewModelScope.launch {
            runCatching { repository.seedSampleData() }
            load(force = true)
        }
    }
}
