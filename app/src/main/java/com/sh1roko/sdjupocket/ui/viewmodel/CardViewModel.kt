package com.sh1roko.sdjupocket.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.contracts.card.CardData
import com.sh1roko.sdjupocket.contracts.card.CardRange
import com.sh1roko.sdjupocket.contracts.card.TransactionPage
import com.sh1roko.sdjupocket.contracts.card.cardToday
import com.sh1roko.sdjupocket.di.ServiceLocator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CardUiState(
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val data: CardData = CardData(),
    val error: String? = null,
    /** 流水的时间范围 */
    val range: CardRange = CardRange.ThisWeek,
    val transactions: TransactionPage = TransactionPage(range = CardRange.ThisWeek),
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

// The view model outlives an individual visit. Retain the last completed read across visits, including
// cancellation midway through a read. StateFlow replays only the newest revision on return.
internal suspend fun observeCardHistory(
    updates: StateFlow<Long>,
    subscribers: StateFlow<Int>,
    onReturn: () -> Unit = {},
    reload: suspend () -> Unit,
) {
    var applied = updates.value
    var visited = false
    subscribers.map { it > 0 }.distinctUntilChanged().collectLatest { visible ->
        if (!visible) return@collectLatest
        var returning = visited
        visited = true
        updates.collect { revision ->
            if (revision != applied) {
                reload()
                applied = revision
            }
            if (returning) {
                returning = false
                onReturn()
            }
        }
    }
}

/** 校园卡 MVVM：余额 + 周/月/年/累计消费 + 常消费商户 + 按时间范围查看流水。 */
class CardViewModel : ViewModel() {

    private val binding = ServiceLocator.card

    private val _uiState = MutableStateFlow(CardUiState())
    val uiState: StateFlow<CardUiState> = _uiState.asStateFlow()

    private var transactionRequest = 0L
    // Reading the summary can finish before a page read is cancelled by navigation.
    private var transactionRevision = -1L
    private var refreshJob: Job? = null

    init {
        observeHistoryBackfill()
        load()
    }

    fun load(force: Boolean = false) = refresh(force, localOnly = false)

    private fun refresh(force: Boolean, localOnly: Boolean) {
        if (_uiState.value.loading) return
        refreshJob = viewModelScope.launch {
            _uiState.update { it.copy(loading = true, refreshing = force, error = null) }
            runCatching { binding.read { if (localOnly) localData() else load(force) } }
                .onSuccess { data ->
                    _uiState.update { it.copy(loading = false, refreshing = false, data = data) }
                    reloadTransactions()
                }
                .onFailure { error ->
                    if (error is CancellationException) throw error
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
                transactions = TransactionPage(range),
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
            binding.read { historyState }.collect { history ->
                _uiState.update { it.copy(backfilling = history.backfilling, historyComplete = history.complete) }
            }
        }
        viewModelScope.launch {
            val updates = binding.read { historyUpdates }
            observeCardHistory(updates, _uiState.subscriptionCount, onReturn = {
                // An empty but successful statement must not trigger a new network request.
                val data = _uiState.value.data
                if (data.recentPending) load()
                else if (data.asOf != null && data.asOf != cardToday()) refresh(force = false, localOnly = true)
            }) {
                val refresh = refreshJob
                refresh?.join()
                if (refresh !== refreshJob) return@observeCardHistory
                val revision = updates.value
                if (_uiState.value.data.revision < revision) {
                    val data = try {
                        binding.read { localData() }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    if (refresh !== refreshJob) return@observeCardHistory
                    if (data != null && data.available) _uiState.update { it.copy(data = data, error = null) }
                }
                if (transactionRevision < revision && !_uiState.value.transactionError) reloadTransactions()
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
        val page = runCatching { binding.read { transactions(current.range, current.visibleRows, current.transactions) } }
            .onFailure { error ->
                if (request == transactionRequest) _uiState.update {
                    it.copy(readingTransactions = false, transactionError = error !is CancellationException)
                }
                if (error is CancellationException) throw error
            }.getOrNull() ?: return
        if (request == transactionRequest) {
            transactionRevision = current.data.revision
            _uiState.update { it.copy(transactions = page, readingTransactions = false) }
        }
    }
}
